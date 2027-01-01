#![forbid(unsafe_code)]
//! Internal sans-I/O `str0m::Rtc` UDP + TURN driver loop for [`crate::engine::RtcAudioSession`].

use std::collections::VecDeque;
use std::io::ErrorKind;
use std::net::{SocketAddr, UdpSocket};
use std::sync::atomic::Ordering;
use std::sync::{mpsc, Arc};
use std::time::{Duration, Instant};

use str0m::bwe::{Bitrate, BweKind};
use str0m::change::{SdpAnswer, SdpOffer, SdpPendingOffer};
use str0m::channel::ChannelId;
use str0m::format::{Codec, FormatParams};
use str0m::media::{Direction, Frequency, MediaKind, Mid, Pt};
use str0m::net::{Protocol, Receive};
use str0m::{Candidate, Event, IceConnectionState, Input, Output, Rtc};
use str0m_proto::crypto::DtlsVersion;

use crate::crypto;
use crate::dtmf::DtmfScheduler;
use crate::engine::{Command, NegotiatedCodec, SessionConfig, SharedState};
use crate::g711;
use crate::stun;
use crate::turn::{TurnClient, TurnServerConfig};
use crate::video::{self, NegotiatedVideoCodec, VideoRxState};

const PT_TELE_8K: u8 = 101;
const PT_TELE_48K: u8 = 110;
const POLL_SLICE_MAX: Duration = Duration::from_millis(5);
const STUN_GATHER_BUDGET: Duration = Duration::from_millis(900);
const TURN_GATHER_BUDGET: Duration = Duration::from_millis(2_000);
const BWE_MIN_KBPS: u64 = 150;
const BWE_DESIRED_KBPS: u64 = 2_500;

pub(crate) struct SessionDriver {
    pub(crate) rtc: Rtc,
    socket: UdpSocket,
    local_host_addr: SocketAddr,
    stun_urls: Vec<String>,
    turn_servers: Vec<TurnServerConfig>,
    use_relay_only: bool,
    enable_video: bool,
    pub(crate) enable_data_channel: bool,
    pub(crate) shared: Arc<SharedState>,
    pub(crate) start_time: Instant,
    candidates_gathered: bool,
    turn_client: Option<TurnClient>,
    pub(crate) audio_mid: Option<Mid>,
    pub(crate) video_mid: Option<Mid>,
    pending_offer: Option<SdpPendingOffer>,
    pub(crate) tx_pt: Option<(Pt, Frequency, NegotiatedCodec)>,
    pub(crate) tx_video_pt: Option<(Pt, NegotiatedVideoCodec)>,
    pub(crate) tx_timestamp: u64,
    dtmf: DtmfScheduler,
    pub(crate) downsample_scratch: Vec<i16>,
    pub(crate) last_rx_tele_event: Option<(u8, u64)>,
    pub(crate) video_rx: VideoRxState,
    pub(crate) signal_dc_id: Option<ChannelId>,
    pub(crate) pending_dc_sends: VecDeque<Vec<u8>>,
    pub(crate) signal_ephemeral_secret: Option<[u8; 32]>,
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
        if config.disable_fingerprint_verification {
            builder = builder.set_fingerprint_verification(false);
        }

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
            turn_servers: config.turn_servers,
            use_relay_only: config.use_relay_only,
            enable_video: config.enable_video,
            enable_data_channel: config.enable_data_channel,
            shared,
            start_time,
            candidates_gathered: false,
            turn_client: None,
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
            signal_dc_id: None,
            pending_dc_sends: VecDeque::new(),
            signal_ephemeral_secret: None,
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
            if let Some(tc) = self.turn_client.as_mut() {
                tc.poll_refresh(&self.socket, now);
                let relayed = tc.relayed_addr();
                let tcp_pkts = tc.poll_tcp_incoming();
                for pkt in tcp_pkts {
                    self.feed_rtc_packet(&pkt.data, pkt.peer, relayed);
                }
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
        if let Some(tc) = self.turn_client.as_mut() {
            tc.deallocate(&self.socket);
        }
        let _ = self.rtc.close();
    }

    fn handle_udp_packet(&mut self, recv_buf: &[u8], n: usize, source: SocketAddr) {
        let Some(bytes) = recv_buf.get(..n) else {
            return;
        };
        if let Some(tc) = self.turn_client.as_mut() {
            if tc.is_udp_server(source) {
                let relayed = tc.relayed_addr();
                if let Some(pkt) = tc.handle_incoming(bytes) {
                    self.feed_rtc_packet(&pkt.data, pkt.peer, relayed);
                }
                return;
            }
        }
        if !self.use_relay_only {
            self.feed_rtc_packet(bytes, source, self.local_host_addr);
        }
    }

    fn feed_rtc_packet(&mut self, bytes: &[u8], source: SocketAddr, destination: SocketAddr) {
        let Ok(contents) = bytes.try_into() else {
            return;
        };
        let input = Input::Receive(
            Instant::now(),
            Receive { proto: Protocol::Udp, source, destination, contents },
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
                Command::CreateSignalOfferV4 { max_bitrate_bps, reply } => {
                    let _ = reply.send(self.handle_create_signal_v4_offer(max_bitrate_bps));
                }
                Command::AcceptSignalOfferV4 {
                    offer_opaque,
                    local_identity_key,
                    remote_identity_key,
                    max_bitrate_bps,
                    reply,
                } => {
                    let _ = reply.send(self.handle_accept_signal_v4_offer(
                        &offer_opaque,
                        &local_identity_key,
                        &remote_identity_key,
                        max_bitrate_bps,
                    ));
                }
                Command::AcceptSignalAnswerV4 {
                    answer_opaque,
                    local_identity_key,
                    remote_identity_key,
                    reply,
                } => {
                    let _ = reply.send(self.handle_accept_signal_v4_answer(
                        &answer_opaque,
                        &local_identity_key,
                        &remote_identity_key,
                    ));
                }
                Command::AddSignalIceCandidate(opaque, reply) => {
                    let _ = reply.send(self.handle_add_signal_ice_candidate(&opaque));
                }
                Command::SendDataChannel(bytes, reply) => {
                    let _ = reply.send(self.handle_send_data_channel(bytes));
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

    pub(crate) fn ensure_candidates_gathered(&mut self) {
        if self.candidates_gathered {
            return;
        }
        self.candidates_gathered = true;
        if !self.use_relay_only {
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
        if !self.turn_servers.is_empty() {
            if let Some(tc) =
                TurnClient::allocate_first(&self.socket, &self.turn_servers, TURN_GATHER_BUDGET)
            {
                let relayed = tc.relayed_addr();
                if let Ok(mut slot) = self.shared.relayed_addr.lock() {
                    *slot = Some(relayed);
                }
                self.turn_client = Some(tc);
                if let Ok(cand) = Candidate::relayed(relayed, self.local_host_addr, "udp") {
                    self.record_local_candidate(cand);
                }
            }
        }
    }

    pub(crate) fn handle_create_offer(&mut self) -> Result<String, String> {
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
        if self.enable_data_channel {
            let _ = sdp_api.add_channel(Self::signal_dc_label().to_owned());
        }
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

    pub(crate) fn handle_set_remote_answer(&mut self, sdp: &str) -> Result<(), String> {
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

    pub(crate) fn handle_set_remote_offer(&mut self, remote_sdp: &str) -> Result<String, String> {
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

    pub(crate) fn handle_add_ice_candidate(&mut self, raw: &str) -> Result<(), String> {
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

    fn poll_rtc_outputs(&mut self) -> Option<Instant> {
        loop {
            match self.rtc.poll_output() {
                Ok(Output::Timeout(t)) => return Some(t),
                Ok(Output::Transmit(tx)) => {
                    if let Some(tc) = self.turn_client.as_mut() {
                        if tx.source == tc.relayed_addr() || self.use_relay_only {
                            tc.send_to_peer(&self.socket, tx.destination, &tx.contents);
                            continue;
                        }
                    }
                    if !self.use_relay_only {
                        let _ = self.socket.send_to(&tx.contents, tx.destination);
                    }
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
            Event::ChannelOpen(cid, _) => self.on_data_channel_open(cid),
            Event::ChannelData(data) => self.on_data_channel_data(&data.data),
            Event::ChannelClose(cid) => self.on_data_channel_close(cid),
            Event::MediaData(data) => self.handle_media_data(&data),
            _ => {}
        }
    }
}
