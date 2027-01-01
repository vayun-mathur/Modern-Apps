#![forbid(unsafe_code)]
//! RFC 4733 DTMF (`telephone-event`) digit mapping, scheduling, and wire encoding.

use std::collections::VecDeque;
use std::time::{Duration, Instant};

use str0m::format::Codec;
use str0m::media::{Frequency, MediaTime, Mid, Pt, TelephoneEvent};
use str0m::Rtc;

/// Standard RFC 4733 DTMF tone duration (100 ms).
pub const DTMF_TONE_DURATION: Duration = Duration::from_millis(100);
/// Standard inter-digit silence gap (70 ms).
pub const DTMF_INTER_DIGIT_GAP: Duration = Duration::from_millis(70);
/// Standard DTMF volume (-10 dBm0).
pub const DTMF_VOLUME: u8 = 10;

/// Map a keypad character (`0-9`, `*`, `#`, `A-D`) to its RFC 4733 event code (`0..=15`).
#[must_use]
pub fn char_to_dtmf_event(ch: char) -> Option<u8> {
    match ch {
        '0'..='9' => u8::try_from(u32::from(ch) - u32::from('0')).ok(),
        '*' => Some(10),
        '#' => Some(11),
        'A' | 'a' => Some(12),
        'B' | 'b' => Some(13),
        'C' | 'c' => Some(14),
        'D' | 'd' => Some(15),
        _ => None,
    }
}

/// Map an RFC 4733 event code (`0..=15`) back to its keypad character.
#[must_use]
pub fn dtmf_event_to_char(code: u8) -> Option<char> {
    match code {
        0..=9 => char::from_u32(u32::from('0') + u32::from(code)),
        10 => Some('*'),
        11 => Some('#'),
        12 => Some('A'),
        13 => Some('B'),
        14 => Some('C'),
        15 => Some('D'),
        _ => None,
    }
}

/// Queued DTMF digit scheduler respecting 100 ms tone + 70 ms inter-digit gap.
#[derive(Debug, Default)]
pub struct DtmfScheduler {
    queue: VecDeque<u8>,
    next_allowed_at: Option<Instant>,
    fallback_packets: VecDeque<(Instant, Pt, u64, Frequency, [u8; 4])>,
}

impl DtmfScheduler {
    /// Parse valid DTMF digits from `digits` and append them to the send queue.
    pub fn enqueue(&mut self, digits: &str) {
        for ch in digits.chars() {
            if let Some(code) = char_to_dtmf_event(ch) {
                self.queue.push_back(code);
            }
        }
    }

    /// Next instant when the scheduler needs to be polled, if any work is pending.
    #[must_use]
    pub fn next_wake(&self, now: Instant) -> Option<Instant> {
        if let Some((at, ..)) = self.fallback_packets.front() {
            return Some(*at);
        }
        if self.queue.is_empty() {
            return None;
        }
        Some(self.next_allowed_at.unwrap_or(now).max(now))
    }

    /// Pump any due DTMF digits or fallback packets into `rtc`.
    pub fn poll(
        &mut self,
        rtc: &mut Rtc,
        mid: Mid,
        audio_pt: Pt,
        audio_freq: Frequency,
        audio_rtp_ts: u64,
        now: Instant,
    ) {
        // First flush any due fallback raw RFC 4733 packets.
        while let Some(&(at, tele_pt, ts, freq, payload)) = self.fallback_packets.front() {
            if at > now {
                return;
            }
            let _ = self.fallback_packets.pop_front();
            if let Some(writer) = rtc.writer(mid) {
                let _ = writer.write(tele_pt, now, MediaTime::new(ts, freq), payload);
            }
        }

        if let Some(next_at) = self.next_allowed_at {
            if now < next_at {
                return;
            }
        }

        let Some(event_code) = self.queue.pop_front() else {
            return;
        };

        let tele_event = TelephoneEvent {
            event: event_code,
            end: true,
            volume: DTMF_VOLUME,
            duration: DTMF_TONE_DURATION,
        };

        let rtp_time = MediaTime::new(audio_rtp_ts, audio_freq);
        let written_native = rtc.writer(mid).is_some_and(|writer| {
            writer.telephone_event(tele_event).write(audio_pt, now, rtp_time, []).is_ok()
        });

        if !written_native {
            // Fallback: remote negotiated a telephone-event PT at a different clock rate
            // (e.g. Opus 48 kHz with telephone-event/8000 only). Emit standard 20 ms
            // updates plus 3x end-of-event packets directly on the negotiated tele PT.
            if let Some((tele_pt, tele_freq)) = find_negotiated_tele_pt(rtc, mid) {
                let rate = u64::from(tele_freq.get());
                let scaled_ts = audio_rtp_ts
                    .saturating_mul(rate)
                    .checked_div(u64::from(audio_freq.get()))
                    .unwrap_or(0);
                self.schedule_fallback_tone(event_code, tele_pt, tele_freq, scaled_ts, now);
            }
        }

        self.next_allowed_at = Some(now + DTMF_TONE_DURATION + DTMF_INTER_DIGIT_GAP);
    }

    fn schedule_fallback_tone(
        &mut self,
        event: u8,
        tele_pt: Pt,
        freq: Frequency,
        start_ts: u64,
        now: Instant,
    ) {
        let rate = u64::from(freq.get());
        // 20, 40, 60, 80 ms intermediate updates + 3x 100 ms end-of-event reports.
        for step_ms in [20u64, 40, 60, 80] {
            let dur_units = u16::try_from((rate * step_ms) / 1_000).unwrap_or(u16::MAX);
            let mut payload = [event, DTMF_VOLUME & 0x3F, 0, 0];
            payload[2..4].copy_from_slice(&dur_units.to_be_bytes());
            self.fallback_packets.push_back((
                now + Duration::from_millis(step_ms),
                tele_pt,
                start_ts,
                freq,
                payload,
            ));
        }
        let end_units = u16::try_from((rate * 100) / 1_000).unwrap_or(u16::MAX);
        let mut end_payload = [event, 0x80 | (DTMF_VOLUME & 0x3F), 0, 0];
        end_payload[2..4].copy_from_slice(&end_units.to_be_bytes());
        for rep in 0..3u64 {
            self.fallback_packets.push_back((
                now + Duration::from_millis(100 + rep * 5),
                tele_pt,
                start_ts,
                freq,
                end_payload,
            ));
        }
    }
}

fn find_negotiated_tele_pt(rtc: &Rtc, mid: Mid) -> Option<(Pt, Frequency)> {
    let media = rtc.media(mid)?;
    let remote_pts = media.remote_pts();
    for param in rtc.codec_config().iter() {
        if param.spec().codec == Codec::Tele && remote_pts.contains(&param.pt()) {
            return Some((param.pt(), param.spec().clock_rate));
        }
    }
    None
}
