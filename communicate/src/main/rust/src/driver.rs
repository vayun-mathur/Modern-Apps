#![forbid(unsafe_code)]
//! Internal sans-I/O `str0m::Rtc` UDP driver loop for [`crate::engine::RtcAudioSession`].

use std::io::ErrorKind;
use std::net::{SocketAddr, UdpSocket};
use std::sync::atomic::Ordering;
use std::sync::{mpsc, Arc};
use std::time::{Duration, Instant};

use str0m::change::{SdpAnswer, SdpOffer, SdpPendingOffer};
use str0m::format::{Codec, CodecExtra, FormatParams};
use str0m::media::{Direction, Frequency, MediaKind, MediaTime, Mid, Pt};
use str0m::net::{Protocol, Receive};
use str0m::{Candidate, Event, IceConnectionState, Input, Output, Rtc};
use str0m_proto::crypto::DtlsVersion;

use crate::crypto;
use crate::dtmf::DtmfScheduler;
use crate::engine::{Command, NegotiatedCodec, SessionConfig, SharedState};
use crate::g711::{self, downsample_48k_to_8k, encode_alaw, encode_ulaw, le_bytes_to_pcm16};
use crate::jitter::FrameCodec;
use crate::stun;

const PT_TELE_8K: u8 = 101;
const PT_TELE_48K: u8 = 110;
const POLL_SLICE_MAX: Duration = Duration::from_millis(5);
const STUN_GATHER_BUDGET: Duration = Duration::from_millis(900);

pub(crate) struct SessionDriver {
    rtc: Rtc,
    socket: UdpSocket,
    local_host_addr: SocketAddr,
    stun_urls: Vec<String>,
    shared: Arc<SharedState>,
    start_time: Instant,
    candidates_gathered: bool,
    audio_mid: Option<Mid>,
    pending_offer: Option<SdpPendingOffer>,
    tx_pt: Option<(Pt, Frequency, NegotiatedCodec)>,
    tx_timestamp: u64,
    dtmf: DtmfScheduler,
    downsample_scratch: Vec<i16>,
    last_rx_tele_event: Option<(u8, u64)>,
}

impl SessionDriver {
    pub(crate) fn new(
        socket: UdpSocket,
        local_host_addr: SocketAddr,
        config: SessionConfig,
        shared: Arc<SharedState>,
    ) -> Self {
        let start_time = Instant::now();
        let mut builder = Rtc::builder()
            .set_crypto_provider(Arc::new(crypto::pure_rust_provider()))
            .set_dtls_version(DtlsVersion::Dtls12)
            .clear_codecs();

        let allow = |c: NegotiatedCodec| {
            config.allowed_codecs.as_ref().is_none_or(|list| list.contains(&c))
        };
        if allow(NegotiatedCodec::Opus) {
            builder = builder.enable_opus(true, false);
        }
        if allow(NegotiatedCodec::Pcmu) {
            builder = builder.enable_pcmu(true, false);
        }
        if allow(NegotiatedCodec::Pcma) {
            builder = builder.enable_pcma(true, false);
        }
        builder = builder.enable_comfort_noise(true);

        builder.codec_config().add_config(
            PT_TELE_8K.into(),
            None,
            Codec::Tele,
            Frequency::EIGHT_KHZ,
            None,
            FormatParams::default(),
        );
        builder.codec_config().add_config(
            PT_TELE_48K.into(),
            None,
            Codec::Tele,
            Frequency::FORTY_EIGHT_KHZ,
            None,
            FormatParams::default(),
        );

        let rtc = builder.build(start_time);

        Self {
            rtc,
            socket,
            local_host_addr,
            stun_urls: config.stun_urls,
            shared,
            start_time,
            candidates_gathered: false,
            audio_mid: None,
            pending_offer: None,
            tx_pt: None,
            tx_timestamp: 0,
            dtmf: DtmfScheduler::default(),
            downsample_scratch: Vec::with_capacity(g711::FRAME_SAMPLES_8K),
            last_rx_tele_event: None,
        }
    }

    pub(crate) fn run(&mut self, cmd_rx: mpsc::Receiver<Command>) {
        let mut recv_buf = vec![0u8; 2048];
        loop {
            if self.drain_commands(&cmd_rx) {
                break;
            }
            if !self.rtc.is_alive() {
                break;
            }
            let now = Instant::now();
            if let (Some(mid), Some((pt, freq, _))) = (self.audio_mid, self.tx_pt) {
                self.dtmf.poll(&mut self.rtc, mid, pt, freq, self.tx_timestamp, now);
            }
            let Some(next_timeout) = self.poll_rtc_outputs() else {
                break;
            };
            let dtmf_wake = self.dtmf.next_wake(now);
            let effective_deadline = match dtmf_wake {
                Some(w) => w.min(next_timeout),
                None => next_timeout,
            };
            let wait = effective_deadline
                .saturating_duration_since(Instant::now())
                .min(POLL_SLICE_MAX)
                .max(Duration::from_millis(1));
            let _ = self.socket.set_read_timeout(Some(wait));

            match self.socket.recv_from(&mut recv_buf) {
                Ok((n, source)) => {
                    if let Some(bytes) = recv_buf.get(..n) {
                        if let Ok(contents) = bytes.try_into() {
                            let input = Input::Receive(
                                Instant::now(),
                                Receive {
                                    proto: Protocol::Udp,
                                    source,
                                    destination: self.local_host_addr,
                                    contents,
                                },
                            );
                            if self.rtc.accepts(&input) {
                                let _ = self.rtc.handle_input(input);
                            }
                        }
                    }
                }
                Err(e) if matches!(e.kind(), ErrorKind::WouldBlock | ErrorKind::TimedOut) => {
                    let _ = self.rtc.handle_input(Input::Timeout(Instant::now()));
                }
                Err(_) => {
                    let _ = self.rtc.handle_input(Input::Timeout(Instant::now()));
                }
            }
        }
        let _ = self.rtc.close();
    }

    fn drain_commands(&mut self, cmd_rx: &mpsc::Receiver<Command>) -> bool {
        while let Ok(cmd) = cmd_rx.try_recv() {
            match cmd {
                Command::CreateOffer(reply) => {
                    let _ = reply.send(self.handle_create_offer());
                }
                Command::SetRemoteAnswer(sdp, reply) => {
                    let _ = reply.send(self.handle_set_remote_answer(&sdp));
                }
                Command::SetRemoteOfferCreateAnswer(sdp, reply) => {
                    let _ = reply.send(self.handle_set_remote_offer(&sdp));
                }
                Command::AddIceCandidate(cand, reply) => {
                    let _ = reply.send(self.handle_add_ice_candidate(&cand));
                }
                Command::PushAudio { payload, is_pcm48 } => {
                    self.handle_push_audio(&payload, is_pcm48);
                }
                Command::SendDtmf(digits) => {
                    self.dtmf.enqueue(&digits);
                }
                Command::Close => {
                    self.rtc.disconnect();
                    return true;
                }
            }
        }
        false
    }

    fn ensure_candidates_gathered(&mut self) {
        if self.candidates_gathered {
            return;
        }
        self.candidates_gathered = true;
        if let Ok(host) = Candidate::host(self.local_host_addr, "udp") {
            let _ = self.rtc.add_local_candidate(host);
        }
        if let Some(srflx_addr) =
            stun::gather_srflx(&self.socket, &self.stun_urls, STUN_GATHER_BUDGET)
        {
            if srflx_addr != self.local_host_addr {
                if let Ok(srflx) =
                    Candidate::server_reflexive(srflx_addr, self.local_host_addr, "udp")
                {
                    let _ = self.rtc.add_local_candidate(srflx);
                }
            }
        }
    }

    fn handle_create_offer(&mut self) -> Result<String, String> {
        self.ensure_candidates_gathered();
        let mut sdp_api = self.rtc.sdp_api();
        let mid = sdp_api.add_media(
            MediaKind::Audio,
            Direction::SendRecv,
            Some("gv_stream".to_owned()),
            Some("gv_audio".to_owned()),
            None,
        );
        let Some((offer, pending)) = sdp_api.apply() else {
            return Err("SDP offer had no pending changes".to_owned());
        };
        self.audio_mid = Some(mid);
        self.pending_offer = Some(pending);
        Ok(offer.to_sdp_string())
    }

    fn handle_set_remote_answer(&mut self, sdp: &str) -> Result<(), String> {
        let pending =
            self.pending_offer.take().ok_or_else(|| "no pending local SDP offer".to_owned())?;
        let answer = SdpAnswer::from_sdp_string(sdp)
            .map_err(|e| format!("invalid remote SDP answer: {e}"))?;
        self.rtc
            .sdp_api()
            .accept_answer(pending, answer)
            .map_err(|e| format!("failed to accept SDP answer: {e}"))?;
        self.refresh_negotiated_codec();
        Ok(())
    }

    fn handle_set_remote_offer(&mut self, remote_sdp: &str) -> Result<String, String> {
        self.ensure_candidates_gathered();
        let offer = SdpOffer::from_sdp_string(remote_sdp)
            .map_err(|e| format!("invalid remote SDP offer: {e}"))?;
        let answer = self
            .rtc
            .sdp_api()
            .accept_offer(offer)
            .map_err(|e| format!("failed to accept SDP offer: {e}"))?;
        let _ = self.poll_rtc_outputs();
        self.refresh_negotiated_codec();
        Ok(answer.to_sdp_string())
    }

    fn handle_add_ice_candidate(&mut self, raw: &str) -> Result<(), String> {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            return Ok(());
        }
        let cand = Candidate::from_sdp_string(trimmed)
            .map_err(|e| format!("invalid ICE candidate: {e}"))?;
        self.rtc.add_remote_candidate(cand);
        Ok(())
    }

    fn handle_push_audio(&mut self, payload: &[u8], is_pcm48: bool) {
        if self.shared.muted.load(Ordering::Relaxed) || !self.rtc.is_connected() {
            return;
        }
        let (Some(mid), Some((pt, freq, codec))) = (self.audio_mid, self.tx_pt) else {
            return;
        };
        let encoded: Vec<u8> = match (codec, is_pcm48) {
            (NegotiatedCodec::Opus, false) => payload.to_vec(),
            (NegotiatedCodec::Pcmu, true) => {
                let pcm48 = le_bytes_to_pcm16(payload);
                downsample_48k_to_8k(&pcm48, &mut self.downsample_scratch);
                encode_ulaw(&self.downsample_scratch)
            }
            (NegotiatedCodec::Pcma, true) => {
                let pcm48 = le_bytes_to_pcm16(payload);
                downsample_48k_to_8k(&pcm48, &mut self.downsample_scratch);
                encode_alaw(&self.downsample_scratch)
            }
            (NegotiatedCodec::Pcmu | NegotiatedCodec::Pcma, false) => payload.to_vec(),
            _ => return,
        };
        if encoded.is_empty() {
            return;
        }
        let tick_step = match codec {
            NegotiatedCodec::Opus => 960u64,
            NegotiatedCodec::Pcmu | NegotiatedCodec::Pcma => {
                u64::try_from(encoded.len()).unwrap_or(160)
            }
            NegotiatedCodec::Unknown => return,
        };
        let media_time = MediaTime::new(self.tx_timestamp, freq);
        self.tx_timestamp = self.tx_timestamp.saturating_add(tick_step);
        if let Some(writer) = self.rtc.writer(mid) {
            let _ = writer.write(pt, Instant::now(), media_time, encoded);
        }
    }

    fn refresh_negotiated_codec(&mut self) {
        let Some(mid) = self.audio_mid else {
            return;
        };
        let Some(media) = self.rtc.media(mid) else {
            return;
        };
        let remote_pts = media.remote_pts();
        for pt in remote_pts {
            if let Some(param) = self.rtc.codec_config().find(|p| p.pt() == *pt) {
                let mapped = match param.spec().codec {
                    Codec::Opus => Some(NegotiatedCodec::Opus),
                    Codec::PCMU => Some(NegotiatedCodec::Pcmu),
                    Codec::PCMA => Some(NegotiatedCodec::Pcma),
                    _ => None,
                };
                if let Some(codec) = mapped {
                    self.tx_pt = Some((*pt, param.spec().clock_rate, codec));
                    self.shared.codec.store(codec as u8, Ordering::Relaxed);
                    return;
                }
            }
        }
    }

    fn poll_rtc_outputs(&mut self) -> Option<Instant> {
        loop {
            match self.rtc.poll_output() {
                Ok(Output::Timeout(t)) => return Some(t),
                Ok(Output::Transmit(tx)) => {
                    let _ = self.socket.send_to(&tx.contents, tx.destination);
                }
                Ok(Output::Event(ev)) => self.handle_event(ev),
                Err(_) => return None,
            }
        }
    }

    fn handle_event(&mut self, ev: Event) {
        match ev {
            Event::Connected => {
                self.shared.connected.store(true, Ordering::Relaxed);
                self.refresh_negotiated_codec();
            }
            Event::IceConnectionStateChange(state) => {
                if state == IceConnectionState::Disconnected {
                    self.shared.connected.store(false, Ordering::Relaxed);
                }
            }
            Event::MediaAdded(added) => {
                if added.kind == MediaKind::Audio && self.audio_mid.is_none() {
                    self.audio_mid = Some(added.mid);
                }
                self.refresh_negotiated_codec();
            }
            Event::MediaData(data) => {
                if let CodecExtra::Tele(tele) = data.codec_extra {
                    if tele.end {
                        let key = (tele.event, data.time.numer());
                        if self.last_rx_tele_event != Some(key) {
                            self.last_rx_tele_event = Some(key);
                            if let Ok(mut rx_dtmf) = self.shared.received_dtmf.lock() {
                                rx_dtmf.push(tele.event);
                            }
                        }
                    }
                    return;
                }
                let frame_codec = match data.params.spec().codec {
                    Codec::Opus => FrameCodec::Opus,
                    Codec::PCMU => FrameCodec::Pcmu,
                    Codec::PCMA => FrameCodec::Pcma,
                    _ => return,
                };
                let seq16 = (**data.seq_range.start() & 0xFFFF) as u16;
                let arrival_ms = i64::try_from(
                    Instant::now().saturating_duration_since(self.start_time).as_millis(),
                )
                .unwrap_or(i64::MAX);
                if let Ok(mut jb) = self.shared.jitter.lock() {
                    jb.push(seq16, arrival_ms, frame_codec, data.data.to_vec());
                }
            }
            _ => {}
        }
    }
}
