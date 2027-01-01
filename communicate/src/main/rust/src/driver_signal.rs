#![forbid(unsafe_code)]
//! Signal 1:1 V4 offer/answer/ICE & SCTP `DataChannel` handlers for [`crate::driver::SessionDriver`].
//!
//! Uses `str0m::Rtc::direct_api()` so Signal V4 calls (which carry no SDP on the wire) establish
//! deterministic audio/video `Mid`s (`"0"`/`"1"`), fixed SSRCs, ICE credentials, DTLS 1.2, and
//! out-of-band negotiated SCTP `DataChannel` (`signal-data`, stream `0`) directly from
//! `ConnectionParametersV4`.

use std::sync::atomic::Ordering;

use str0m::channel::{ChannelConfig, ChannelId};
use str0m::crypto::Fingerprint;
use str0m::format::Codec;
use str0m::media::{Frequency, MediaKind, Mid};
use str0m::IceCreds;

use crate::driver::SessionDriver;
use crate::engine::NegotiatedCodec;
use crate::signal_call::{
    decode_answer_v4, decode_ice_candidate, decode_offer_v4, derive_v4_srtp_keys, encode_answer_v4,
    encode_offer_v4, generate_ephemeral_x25519, ConnectionParametersV4, SignalSrtpKeys,
    SignalVideoCodecType,
};
use crate::signal_dc::{DataChannelEvent, SIGNAL_DC_LABEL};
use crate::video::NegotiatedVideoCodec;

const DEFAULT_MAX_BITRATE_BPS: u64 = 2_500_000;
const CALLER_AUDIO_SSRC: u32 = 0x1001;
const CALLER_VIDEO_SSRC: u32 = 0x2001;
const CALLER_VIDEO_RTX_SSRC: u32 = 0x2002;
const CALLEE_AUDIO_SSRC: u32 = 0x1003;
const CALLEE_VIDEO_SSRC: u32 = 0x2003;
const CALLEE_VIDEO_RTX_SSRC: u32 = 0x2004;

impl SessionDriver {
    pub(crate) fn handle_create_signal_v4_offer(
        &mut self,
        max_bitrate_bps: u64,
    ) -> Result<(Vec<u8>, [u8; 32]), String> {
        self.enable_data_channel = true;
        self.ensure_candidates_gathered();
        let creds = self.rtc.direct_api().local_ice_credentials();
        let (secret, public) = generate_ephemeral_x25519();
        self.signal_ephemeral_secret = Some(secret);

        let codecs = vec![SignalVideoCodecType::H264ConstrainedBaseline, SignalVideoCodecType::Vp8];
        let v4 = ConnectionParametersV4 {
            public_key: Some(public.to_vec()),
            ice_ufrag: Some(creds.ufrag),
            ice_pwd: Some(creds.pass),
            max_bitrate_bps: Some(if max_bitrate_bps > 0 {
                max_bitrate_bps
            } else {
                DEFAULT_MAX_BITRATE_BPS
            }),
            encode_only_video_codecs: codecs.clone(),
            decode_only_video_codecs: codecs,
        };
        Ok((encode_offer_v4(&v4), public))
    }

    pub(crate) fn handle_accept_signal_v4_offer(
        &mut self,
        offer_opaque: &[u8],
        local_identity_key: &[u8],
        remote_identity_key: &[u8],
        max_bitrate_bps: u64,
    ) -> Result<(Vec<u8>, SignalSrtpKeys), String> {
        self.enable_data_channel = true;
        self.ensure_candidates_gathered();
        let remote_v4 = decode_offer_v4(offer_opaque)?;
        let remote_pub = remote_v4
            .public_key
            .as_deref()
            .ok_or_else(|| "Signal V4 offer missing public_key".to_owned())?;
        let (secret, public) = generate_ephemeral_x25519();
        let keys = derive_v4_srtp_keys(
            &secret,
            remote_pub,
            remote_identity_key,
            local_identity_key,
            None,
        )?;
        self.signal_ephemeral_secret = Some(secret);

        self.configure_signal_direct_session(false, &remote_v4)?;

        let creds = self.rtc.direct_api().local_ice_credentials();
        let codecs = vec![SignalVideoCodecType::H264ConstrainedBaseline, SignalVideoCodecType::Vp8];
        let local_v4 = ConnectionParametersV4 {
            public_key: Some(public.to_vec()),
            ice_ufrag: Some(creds.ufrag),
            ice_pwd: Some(creds.pass),
            max_bitrate_bps: Some(if max_bitrate_bps > 0 {
                max_bitrate_bps
            } else {
                DEFAULT_MAX_BITRATE_BPS
            }),
            encode_only_video_codecs: codecs.clone(),
            decode_only_video_codecs: codecs,
        };
        Ok((encode_answer_v4(&local_v4), keys))
    }

    pub(crate) fn handle_accept_signal_v4_answer(
        &mut self,
        answer_opaque: &[u8],
        local_identity_key: &[u8],
        remote_identity_key: &[u8],
    ) -> Result<SignalSrtpKeys, String> {
        let remote_v4 = decode_answer_v4(answer_opaque)?;
        let remote_pub = remote_v4
            .public_key
            .as_deref()
            .ok_or_else(|| "Signal V4 answer missing public_key".to_owned())?;
        let secret = self
            .signal_ephemeral_secret
            .ok_or_else(|| "no local Signal V4 offer ephemeral key".to_owned())?;
        let keys = derive_v4_srtp_keys(
            &secret,
            remote_pub,
            local_identity_key,
            remote_identity_key,
            None,
        )?;
        self.configure_signal_direct_session(true, &remote_v4)?;
        Ok(keys)
    }

    fn configure_signal_direct_session(
        &mut self,
        is_caller: bool,
        remote_v4: &ConnectionParametersV4,
    ) -> Result<(), String> {
        let ufrag = remote_v4
            .ice_ufrag
            .as_deref()
            .filter(|s| !s.is_empty())
            .ok_or("Signal V4 missing ice_ufrag")?;
        let pwd = remote_v4
            .ice_pwd
            .as_deref()
            .filter(|s| !s.is_empty())
            .ok_or("Signal V4 missing ice_pwd")?;

        let opus_pt = self
            .rtc
            .codec_config()
            .find(|p| p.spec().codec == Codec::Opus)
            .map(|p| p.pt())
            .ok_or("Opus codec not configured")?;
        let want_h264 = remote_v4.decode_only_video_codecs.is_empty()
            || remote_v4
                .decode_only_video_codecs
                .contains(&SignalVideoCodecType::H264ConstrainedBaseline);
        let video_choice = self
            .rtc
            .codec_config()
            .find(|p| {
                if want_h264 {
                    p.spec().codec == Codec::H264
                } else {
                    p.spec().codec == Codec::Vp8
                }
            })
            .or_else(|| self.rtc.codec_config().find(|p| p.spec().codec == Codec::Vp8))
            .map(|p| {
                let c = if p.spec().codec == Codec::H264 {
                    NegotiatedVideoCodec::H264
                } else {
                    NegotiatedVideoCodec::Vp8
                };
                (p.pt(), c)
            });

        let audio_mid = Mid::from("0");
        let video_mid = Mid::from("1");
        let (tx_a, tx_v, tx_rtx, rx_a, rx_v, rx_rtx) = if is_caller {
            (
                CALLER_AUDIO_SSRC,
                CALLER_VIDEO_SSRC,
                CALLER_VIDEO_RTX_SSRC,
                CALLEE_AUDIO_SSRC,
                CALLEE_VIDEO_SSRC,
                CALLEE_VIDEO_RTX_SSRC,
            )
        } else {
            (
                CALLEE_AUDIO_SSRC,
                CALLEE_VIDEO_SSRC,
                CALLEE_VIDEO_RTX_SSRC,
                CALLER_AUDIO_SSRC,
                CALLER_VIDEO_SSRC,
                CALLER_VIDEO_RTX_SSRC,
            )
        };

        let mut direct = self.rtc.direct_api();
        direct.set_ice_controlling(is_caller);
        direct
            .set_remote_ice_credentials(IceCreds { ufrag: ufrag.to_owned(), pass: pwd.to_owned() });
        let _ = direct.declare_media(audio_mid, MediaKind::Audio);
        let _ = direct.declare_stream_tx(tx_a.into(), None, audio_mid, None);
        let _ = direct.expect_stream_rx(rx_a.into(), None, audio_mid, None);

        if video_choice.is_some() {
            let _ = direct.declare_media(video_mid, MediaKind::Video);
            let _ = direct.declare_stream_tx(tx_v.into(), Some(tx_rtx.into()), video_mid, None);
            let _ = direct.expect_stream_rx(rx_v.into(), Some(rx_rtx.into()), video_mid, None);
            direct.enable_twcc_feedback();
        }

        direct.set_remote_fingerprint(Fingerprint {
            hash_func: "sha-256".to_owned(),
            bytes: vec![0u8; 32],
        });
        direct.start_dtls(is_caller).map_err(|e| format!("Signal V4 DTLS start failed: {e}"))?;
        direct.start_sctp(is_caller);
        let dc_cfg = ChannelConfig {
            label: SIGNAL_DC_LABEL.to_owned(),
            negotiated: Some(0),
            ..Default::default()
        };
        let cid = direct.create_data_channel(dc_cfg);

        self.audio_mid = Some(audio_mid);
        self.tx_pt = Some((opus_pt, Frequency::FORTY_EIGHT_KHZ, NegotiatedCodec::Opus));
        self.shared.codec.store(NegotiatedCodec::Opus as u8, Ordering::Relaxed);
        if let Some((vpt, vcodec)) = video_choice {
            self.video_mid = Some(video_mid);
            self.tx_video_pt = Some((vpt, vcodec));
            self.shared.video_codec.store(vcodec as u8, Ordering::Relaxed);
        }
        self.signal_dc_id = Some(cid);
        Ok(())
    }

    pub(crate) fn handle_add_signal_ice_candidate(&mut self, opaque: &[u8]) -> Result<(), String> {
        let decoded = decode_ice_candidate(opaque)?;
        if let Some(sdp) = decoded.added_v3_sdp {
            if !sdp.trim().is_empty() {
                self.handle_add_ice_candidate(&sdp)?;
            }
        }
        Ok(())
    }

    pub(crate) fn handle_send_data_channel(&mut self, bytes: Vec<u8>) -> Result<(), String> {
        if bytes.is_empty() {
            return Ok(());
        }
        if self.shared.dc_open.load(Ordering::Acquire) {
            if let Some(cid) = self.signal_dc_id {
                if let Some(mut chan) = self.rtc.channel(cid) {
                    let _ = chan
                        .write(true, &bytes)
                        .map_err(|e| format!("SCTP data channel write failed: {e}"))?;
                    return Ok(());
                }
            }
        }
        if self.pending_dc_sends.len() < 32 {
            self.pending_dc_sends.push_back(bytes);
        }
        Ok(())
    }

    pub(crate) fn on_data_channel_open(&mut self, cid: ChannelId) {
        self.signal_dc_id = Some(cid);
        self.shared.dc_open.store(true, Ordering::Release);
        if let Ok(mut q) = self.shared.dc_events.lock() {
            q.push_event(DataChannelEvent::ChannelOpen);
        }
        while let Some(queued) = self.pending_dc_sends.pop_front() {
            if let Some(mut chan) = self.rtc.channel(cid) {
                let _ = chan.write(true, &queued);
            }
        }
    }

    pub(crate) fn on_data_channel_data(&mut self, bytes: &[u8]) {
        if let Ok(mut q) = self.shared.dc_events.lock() {
            q.push_raw_message(bytes);
        }
    }

    pub(crate) fn on_data_channel_close(&mut self, cid: ChannelId) {
        if self.signal_dc_id == Some(cid) {
            self.signal_dc_id = None;
            self.shared.dc_open.store(false, Ordering::Release);
            if let Ok(mut q) = self.shared.dc_events.lock() {
                q.push_event(DataChannelEvent::ChannelClosed);
            }
        }
    }

    pub(crate) fn signal_dc_label() -> &'static str {
        SIGNAL_DC_LABEL
    }
}
