#![forbid(unsafe_code)]
//! Internal sans-I/O `str0m::Rtc` UDP driver loop for [`crate::engine::RtcAudioSession`].

use std::io::ErrorKind;
use std::net::{SocketAddr, UdpSocket};
use std::sync::atomic::Ordering;
use std::sync::{mpsc, Arc};
use std::time::{Duration, Instant};

use str0m::bwe::{Bitrate, BweKind};
use str0m::change::{SdpAnswer, SdpOffer, SdpPendingOffer};
use str0m::format::{Codec, CodecExtra, FormatParams};
use str0m::media::{
    Direction, Frequency, KeyframeRequestKind, MediaData, MediaKind, MediaTime, Mid, Pt,
};
use str0m::net::{Protocol, Receive};
use str0m::{Candidate, Event, IceConnectionState, Input, Output, Rtc};
use str0m_proto::crypto::DtlsVersion;

use crate::crypto;
use crate::dtmf::DtmfScheduler;
use crate::engine::{Command, NegotiatedCodec, SessionConfig, SharedState};
use crate::g711::{self, downsample_48k_to_8k, encode_alaw, encode_ulaw, le_bytes_to_pcm16};
use crate::jitter::FrameCodec;
use crate::stun;
use crate::video::{self, NegotiatedVideoCodec, VideoRxState};

const PT_TELE_8K: u8 = 101;
const PT_TELE_48K: u8 = 110;
const POLL_SLICE_MAX: Duration = Duration::from_millis(5);
const STUN_GATHER_BUDGET: Duration = Duration::from_millis(900);
const BWE_MIN_KBPS: u64 = 150;
const BWE_DESIRED_KBPS: u64 = 2_500;

pub(crate) struct SessionDriver {
    rtc: Rtc,
    socket: UdpSocket,
    local_host_addr: SocketAddr,
    stun_urls: Vec<String>,
    enable_video: bool,
    shared: Arc<SharedState>,
    start_time: Instant,
    candidates_gathered: bool,
    audio_mid: Option<Mid>,
    video_mid: Option<Mid>,
    pending_offer: Option<SdpPendingOffer>,
    tx_pt: Option<(Pt, Frequency, NegotiatedCodec)>,
    tx_video_pt: Option<(Pt, NegotiatedVideoCodec)>,
    tx_timestamp: u64,
    dtmf: DtmfScheduler,
    downsample_scratch: Vec<i16>,
    last_rx_tele_event: Option<(u8, u64)>,
    video_rx: VideoRxState,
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

        for (pt, freq) in
            [(PT_TELE_8K, Frequency::EIGHT_KHZ), (PT_TELE_48K, Frequency::FORTY_EIGHT_KHZ)]
        {
            builder.codec_config().add_config(
                pt.into(),
                None,
                Codec::Tele,
                freq,
                None,
                FormatParams::default(),
            );
        }

        if config.enable_video {
            builder =
                video::configure_video_codecs(builder, config.allowed_video_codecs.as_deref());
        }

        Self {
            rtc: builder.build(start_time),
            socket,
            local_host_addr,
            stun_urls: config.stun_urls,
            enable_video: config.enable_video,
            shared,
            start_time,
            candidates_gathered: false,
            audio_mid: None,
            video_mid: None,
            pending_offer: None,
            tx_pt: None,
            tx_video_pt: None,
            tx_timestamp: 0,
            dtmf: DtmfScheduler::default(),
            downsample_scratch: Vec::with_capacity(g711::FRAME_SAMPLES_8K),
            last_rx_tele_event: None,
            video_rx: VideoRxState::default(),
        }
    }

    pub(crate) fn run(&mut self, cmd_rx: mpsc::Receiver<Command>) {
        let mut recv_buf = vec![0u8; 2048];
        loop {
            if self.drain_commands(&cmd_rx) || !self.rtc.is_alive() {
                break;
            }
            let now = Instant::now();
            if let (Some(mid), Some((pt, freq, _))) = (self.audio_mid, self.tx_pt) {
                self.dtmf.poll(&mut self.rtc, mid, pt, freq, self.tx_timestamp, now);
            }
            let Some(next_timeout) = self.poll_rtc_outputs() else {
                break;
            };
            let deadline = self.dtmf.next_wake(now).map_or(next_timeout, |w| w.min(next_timeout));
            let wait = deadline
                .saturating_duration_since(Instant::now())
                .min(POLL_SLICE_MAX)
                .max(Duration::from_millis(1));
            let _ = self.socket.set_read_timeout(Some(wait));

            match self.socket.recv_from(&mut recv_buf) {
                Ok((n, source)) => self.handle_udp_packet(&recv_buf, n, source),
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

    fn handle_udp_packet(&mut self, recv_buf: &[u8], n: usize, source: SocketAddr) {
        let Some(bytes) = recv_buf.get(..n) else {
            return;
        };
        let Ok(contents) = bytes.try_into() else {
            return;
        };
        let input = Input::Receive(
            Instant::now(),
            Receive { proto: Protocol::Udp, source, destination: self.local_host_addr, contents },
        );
        if self.rtc.accepts(&input) {
            let _ = self.rtc.handle_input(input);
        }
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
                    self.handle_push_audio(&payload, is_pcm48)
                }
                Command::PushVideo { data, timestamp_90khz, is_keyframe, rotation_deg } => {
                    self.handle_push_video(data, timestamp_90khz, is_keyframe, rotation_deg);
                }
                Command::RequestRemoteKeyframe => self.handle_request_remote_keyframe(),
                Command::SendDtmf(digits) => self.dtmf.enqueue(&digits),
                Command::Close => {
                    self.rtc.disconnect();
                    return true;
                }
            }
        }
        false
    }

    fn record_local_candidate(&mut self, cand: Candidate) {
        if let Some(added) = self.rtc.add_local_candidate(cand) {
            let line = added.to_sdp_string();
            if let Ok(mut queue) = self.shared.local_candidates.lock() {
                queue.push_back(line);
            }
        }
    }

    fn ensure_candidates_gathered(&mut self) {
        if self.candidates_gathered {
            return;
        }
        self.candidates_gathered = true;
        if let Ok(host) = Candidate::host(self.local_host_addr, "udp") {
            self.record_local_candidate(host);
        }
        if let Some(srflx_addr) =
            stun::gather_srflx(&self.socket, &self.stun_urls, STUN_GATHER_BUDGET)
        {
            if srflx_addr != self.local_host_addr {
                if let Ok(srflx) =
                    Candidate::server_reflexive(srflx_addr, self.local_host_addr, "udp")
                {
                    self.record_local_candidate(srflx);
                }
            }
        }
    }

    fn handle_create_offer(&mut self) -> Result<String, String> {
        self.ensure_candidates_gathered();
        let mut sdp_api = self.rtc.sdp_api();
        let audio_mid = sdp_api.add_media(
            MediaKind::Audio,
            Direction::SendRecv,
            Some("rtc_stream".to_owned()),
            Some("rtc_audio".to_owned()),
            None,
        );
        let video_mid = self.enable_video.then(|| {
            sdp_api.add_media(
                MediaKind::Video,
                Direction::SendRecv,
                Some("rtc_stream".to_owned()),
                Some("rtc_video".to_owned()),
                None,
            )
        });
        let Some((offer, pending)) = sdp_api.apply() else {
            return Err("SDP offer had no pending changes".to_owned());
        };
        self.audio_mid = Some(audio_mid);
        if video_mid.is_some() {
            self.video_mid = video_mid;
        }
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
        self.refresh_negotiated_codecs();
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
        self.refresh_negotiated_codecs();
        Ok(answer.to_sdp_string())
    }

    fn handle_add_ice_candidate(&mut self, raw: &str) -> Result<(), String> {
        let trimmed = raw.trim();
        if trimmed.is_empty() {
            return Ok(());
        }
        let normalized = trimmed.strip_prefix("a=").unwrap_or(trimmed);
        let cand = Candidate::from_sdp_string(normalized)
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

    fn handle_push_video(
        &mut self,
        data: Vec<u8>,
        timestamp_90khz: u64,
        is_keyframe: bool,
        rotation_deg: u16,
    ) {
        if !self.shared.video_enabled.load(Ordering::Relaxed)
            || !self.rtc.is_connected()
            || data.is_empty()
        {
            return;
        }
        let (Some(mid), Some((pt, _))) = (self.video_mid, self.tx_video_pt) else {
            return;
        };
        if is_keyframe {
            self.shared.keyframe_requested.store(false, Ordering::Release);
        }
        let media_time = MediaTime::new(timestamp_90khz, Frequency::NINETY_KHZ);
        let orientation = video::degrees_to_orientation(rotation_deg);
        if let Some(writer) = self.rtc.writer(mid) {
            let _ =
                writer.video_orientation(orientation).write(pt, Instant::now(), media_time, data);
        }
    }

    fn handle_request_remote_keyframe(&mut self) {
        let Some(mid) = self.video_mid else {
            return;
        };
        if let Some(mut writer) = self.rtc.writer(mid) {
            if writer.is_request_keyframe_possible(KeyframeRequestKind::Pli) {
                let _ = writer.request_keyframe(None, KeyframeRequestKind::Pli);
            } else if writer.is_request_keyframe_possible(KeyframeRequestKind::Fir) {
                let _ = writer.request_keyframe(None, KeyframeRequestKind::Fir);
            }
        }
    }

    fn refresh_negotiated_codecs(&mut self) {
        if let Some(media) = self.audio_mid.and_then(|mid| self.rtc.media(mid)) {
            for pt in media.remote_pts() {
                let Some(param) = self.rtc.codec_config().find(|p| p.pt() == *pt) else {
                    continue;
                };
                let codec = match param.spec().codec {
                    Codec::Opus => NegotiatedCodec::Opus,
                    Codec::PCMU => NegotiatedCodec::Pcmu,
                    Codec::PCMA => NegotiatedCodec::Pcma,
                    _ => continue,
                };
                self.tx_pt = Some((*pt, param.spec().clock_rate, codec));
                self.shared.codec.store(codec as u8, Ordering::Relaxed);
                break;
            }
        }
        if let Some((pt, codec)) =
            self.video_mid.and_then(|m| video::select_tx_video_pt(&self.rtc, m))
        {
            self.tx_video_pt = Some((pt, codec));
            self.shared.video_codec.store(codec as u8, Ordering::Relaxed);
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
                self.refresh_negotiated_codecs();
                if self.enable_video {
                    self.rtc
                        .bwe()
                        .set_bitrate(Bitrate::kbps(BWE_MIN_KBPS), Bitrate::kbps(BWE_DESIRED_KBPS));
                }
            }
            Event::IceConnectionStateChange(IceConnectionState::Disconnected) => {
                self.shared.connected.store(false, Ordering::Relaxed);
            }
            Event::MediaAdded(added) => {
                if added.kind == MediaKind::Audio && self.audio_mid.is_none() {
                    self.audio_mid = Some(added.mid);
                } else if added.kind == MediaKind::Video && self.video_mid.is_none() {
                    self.video_mid = Some(added.mid);
                }
                self.refresh_negotiated_codecs();
            }
            Event::KeyframeRequest(_) => {
                self.shared.keyframe_requested.store(true, Ordering::Release);
            }
            Event::EgressBitrateEstimate(
                BweKind::Twcc { estimate, .. } | BweKind::Remb { estimate, .. },
            ) => {
                let bps = i64::try_from(estimate.as_u64()).unwrap_or(i64::MAX);
                self.shared.egress_bitrate_bps.store(bps, Ordering::Relaxed);
            }
            Event::MediaData(data) => self.handle_media_data(&data),
            _ => {}
        }
    }

    fn handle_media_data(&mut self, data: &MediaData) {
        if let CodecExtra::Tele(tele) = data.codec_extra {
            let key = (tele.event, data.time.numer());
            if tele.end && self.last_rx_tele_event != Some(key) {
                self.last_rx_tele_event = Some(key);
                if let Ok(mut rx_dtmf) = self.shared.received_dtmf.lock() {
                    rx_dtmf.push(tele.event);
                }
            }
            return;
        }
        match data.params.spec().codec {
            Codec::Opus | Codec::PCMU | Codec::PCMA => {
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
            Codec::H264 | Codec::Vp8 => {
                if let Some(frame) = self.video_rx.process_media_data(data) {
                    if let Ok(mut q) = self.shared.incoming_video.lock() {
                        q.push(frame);
                    }
                }
                if self.video_rx.should_auto_request_keyframe(data.contiguous, Instant::now()) {
                    self.handle_request_remote_keyframe();
                }
            }
            _ => {}
        }
    }
}
