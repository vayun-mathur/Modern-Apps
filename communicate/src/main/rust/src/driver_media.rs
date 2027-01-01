#![forbid(unsafe_code)]
//! Audio/video media push, codec negotiation, RTCP PLI/FIR, and inbound RTP/DTMF handlers
//! for [`crate::driver::SessionDriver`].

use std::sync::atomic::Ordering;
use std::time::Instant;

use str0m::format::{Codec, CodecExtra};
use str0m::media::{Frequency, KeyframeRequestKind, MediaData, MediaTime};

use crate::driver::SessionDriver;
use crate::engine::NegotiatedCodec;
use crate::g711::{downsample_48k_to_8k, encode_alaw, encode_ulaw, le_bytes_to_pcm16};
use crate::jitter::FrameCodec;
use crate::video;

impl SessionDriver {
    pub(crate) fn handle_push_audio(&mut self, payload: &[u8], is_pcm48: bool) {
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

    pub(crate) fn handle_push_video(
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

    pub(crate) fn handle_request_remote_keyframe(&mut self) {
        let Some(mid) = self.video_mid else { return };
        if let Some(mut writer) = self.rtc.writer(mid) {
            if writer.is_request_keyframe_possible(KeyframeRequestKind::Pli) {
                let _ = writer.request_keyframe(None, KeyframeRequestKind::Pli);
            } else if writer.is_request_keyframe_possible(KeyframeRequestKind::Fir) {
                let _ = writer.request_keyframe(None, KeyframeRequestKind::Fir);
            }
        }
    }

    pub(crate) fn refresh_negotiated_codecs(&mut self) {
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

    pub(crate) fn handle_media_data(&mut self, data: &MediaData) {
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
