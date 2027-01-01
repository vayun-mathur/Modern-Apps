#![forbid(unsafe_code)]
//! Pure-Rust Signal 1:1 `DataChannel` control message codec & event queue (`rtp_data.proto` /
//! `RingRTC` `DataChannel` protobuf messages over `str0m`'s built-in SCTP `DataChannel`).

use std::collections::VecDeque;

use crate::proto_wire::{
    read_len_delimited, read_tag, read_varint, skip_field, write_bytes_field, write_varint_field,
};

/// Maximum queued inbound `DataChannel` events before dropping the oldest event.
pub const DC_EVENT_QUEUE_CAPACITY: usize = 64;

/// Default SCTP `DataChannel` label used by Signal 1:1 sessions.
pub const SIGNAL_DC_LABEL: &str = "signal-data";

/// Hangup reason matching `RingRTC` `rtp_data.Hangup.Type`.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum SignalHangupType {
    /// Normal hangup (`0`).
    Normal = 0,
    /// Answered on another sibling device (`1`).
    Accepted = 1,
    /// Declined by callee (`2`).
    Declined = 2,
    /// Callee busy (`3`).
    Busy = 3,
    /// Missing OS call/media permission (`4`).
    NeedPermission = 4,
}

impl SignalHangupType {
    /// Convert a wire value (`0..=4`) into [`SignalHangupType`].
    #[must_use]
    pub fn from_u8(v: u8) -> Self {
        match v {
            1 => Self::Accepted,
            2 => Self::Declined,
            3 => Self::Busy,
            4 => Self::NeedPermission,
            _ => Self::Normal,
        }
    }
}

/// Payload variants carried inside `RingRTC`'s `rtp_data.Message` / `DataChannel` envelope.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SignalDataPayload {
    /// `Connected { id }` — transport/control channel connected notification.
    Connected {
        /// Call identifier.
        call_id: u64,
    },
    /// `Accepted { id }` — callee accepted the call.
    Accepted {
        /// Call identifier.
        call_id: u64,
    },
    /// `Hangup { id, type, deviceId }` — peer terminated the call.
    Hangup {
        /// Call identifier.
        call_id: u64,
        /// Hangup reason code.
        hangup_type: SignalHangupType,
        /// Originating device ID.
        device_id: u32,
    },
    /// `SenderStatus { id, video_enabled, sharing_screen, audio_enabled }`.
    SenderStatus {
        /// Call identifier.
        call_id: u64,
        /// Peer camera/video enabled.
        video_enabled: bool,
        /// Peer screen sharing active.
        screen_sharing: bool,
        /// Optional peer audio enabled flag.
        audio_enabled: Option<bool>,
    },
    /// `ReceiverStatus { id, max_bitrate_bps }` — remote receiver bitrate cap.
    ReceiverStatus {
        /// Call identifier.
        call_id: u64,
        /// Maximum bitrate requested by receiver in bps.
        max_bitrate_bps: u64,
    },
}

/// Envelope matching `RingRTC` `rtp_data.Message` with optional monotonic `seqnum`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SignalDataMessage {
    /// Optional monotonic sequence number for out-of-order rejection.
    pub seqnum: Option<u64>,
    /// Control payload carried in this message.
    pub payload: SignalDataPayload,
}

/// High-level `DataChannel` event delivered to Kotlin / tests.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DataChannelEvent {
    /// SCTP `DataChannel` opened and ready for transmission.
    ChannelOpen,
    /// Received `Connected(call_id)` control message.
    Connected {
        /// Call identifier.
        call_id: u64,
    },
    /// Received `Accepted(call_id)` control message.
    Accepted {
        /// Call identifier.
        call_id: u64,
    },
    /// Received `Hangup` control message.
    Hangup {
        /// Call identifier.
        call_id: u64,
        /// Hangup reason.
        hangup_type: SignalHangupType,
        /// Peer device ID.
        device_id: u32,
    },
    /// Received `SenderStatus` control message.
    SenderStatus {
        /// Call identifier.
        call_id: u64,
        /// Remote video enabled.
        video_enabled: bool,
        /// Remote screen sharing enabled.
        screen_sharing: bool,
        /// Remote audio enabled (`None` if omitted).
        audio_enabled: Option<bool>,
    },
    /// Received `ReceiverStatus` control message.
    ReceiverStatus {
        /// Call identifier.
        call_id: u64,
        /// Requested maximum bitrate in bps.
        max_bitrate_bps: u64,
    },
    /// SCTP `DataChannel` closed.
    ChannelClosed,
}

/// Encode [`SignalDataMessage`] to protobuf bytes compatible with `RingRTC` `rtp_data.Message`.
#[must_use]
pub fn encode_data_message(msg: &SignalDataMessage) -> Vec<u8> {
    let mut out = Vec::with_capacity(32);
    match &msg.payload {
        SignalDataPayload::Accepted { call_id } => {
            let mut sub = Vec::with_capacity(10);
            write_varint_field(&mut sub, 1, *call_id);
            write_bytes_field(&mut out, 1, &sub);
        }
        SignalDataPayload::Hangup { call_id, hangup_type, device_id } => {
            let mut sub = Vec::with_capacity(18);
            write_varint_field(&mut sub, 1, *call_id);
            write_varint_field(&mut sub, 2, u64::from(*hangup_type as u8));
            write_varint_field(&mut sub, 3, u64::from(*device_id));
            write_bytes_field(&mut out, 2, &sub);
        }
        SignalDataPayload::SenderStatus {
            call_id,
            video_enabled,
            screen_sharing,
            audio_enabled,
        } => {
            let mut sub = Vec::with_capacity(18);
            write_varint_field(&mut sub, 1, *call_id);
            write_varint_field(&mut sub, 2, u64::from(*video_enabled));
            write_varint_field(&mut sub, 3, u64::from(*screen_sharing));
            if let Some(audio) = audio_enabled {
                write_varint_field(&mut sub, 4, u64::from(*audio));
            }
            write_bytes_field(&mut out, 3, &sub);
        }
        SignalDataPayload::ReceiverStatus { call_id, max_bitrate_bps } => {
            let mut sub = Vec::with_capacity(20);
            write_varint_field(&mut sub, 1, *call_id);
            write_varint_field(&mut sub, 2, *max_bitrate_bps);
            write_bytes_field(&mut out, 5, &sub);
        }
        SignalDataPayload::Connected { call_id } => {
            let mut sub = Vec::with_capacity(10);
            write_varint_field(&mut sub, 1, *call_id);
            write_bytes_field(&mut out, 6, &sub);
        }
    }
    if let Some(seq) = msg.seqnum {
        write_varint_field(&mut out, 4, seq);
    }
    out
}

/// Decode `RingRTC` `rtp_data.Message` protobuf bytes without panicking on untrusted input.
pub fn decode_data_message(bytes: &[u8]) -> Result<SignalDataMessage, String> {
    let mut pos = 0usize;
    let mut seqnum = None;
    let mut payload = None;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (1, 2) => {
                let id = decode_id_only(read_len_delimited(bytes, &mut pos)?)?;
                payload = Some(SignalDataPayload::Accepted { call_id: id });
            }
            (2, 2) => {
                payload = Some(decode_hangup(read_len_delimited(bytes, &mut pos)?)?);
            }
            (3, 2) => {
                payload = Some(decode_sender_status(read_len_delimited(bytes, &mut pos)?)?);
            }
            (4, 0) => seqnum = Some(read_varint(bytes, &mut pos)?),
            (5, 2) => {
                payload = Some(decode_receiver_status(read_len_delimited(bytes, &mut pos)?)?);
            }
            (6, 2) => {
                let id = decode_id_only(read_len_delimited(bytes, &mut pos)?)?;
                payload = Some(SignalDataPayload::Connected { call_id: id });
            }
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    let payload = payload.ok_or_else(|| "empty Signal DataChannel message".to_owned())?;
    Ok(SignalDataMessage { seqnum, payload })
}

/// Bounded FIFO event queue with monotonic `seqnum` filtering for Signal `DataChannel` events.
#[derive(Debug, Default)]
pub struct IncomingDataChannelQueue {
    events: VecDeque<DataChannelEvent>,
    highest_seqnum: Option<u64>,
}

impl IncomingDataChannelQueue {
    /// Push a raw lifecycle event (`ChannelOpen` / `ChannelClosed`).
    pub fn push_event(&mut self, ev: DataChannelEvent) {
        if self.events.len() >= DC_EVENT_QUEUE_CAPACITY {
            let _ = self.events.pop_front();
        }
        self.events.push_back(ev);
    }

    /// Decode and enqueue an incoming protobuf `DataChannel` message, dropping stale `seqnum`s.
    pub fn push_raw_message(&mut self, bytes: &[u8]) {
        let Ok(msg) = decode_data_message(bytes) else {
            return;
        };
        if let Some(seq) = msg.seqnum {
            if self.highest_seqnum.is_some_and(|hi| seq <= hi) {
                return;
            }
            self.highest_seqnum = Some(seq);
        }
        let ev = match msg.payload {
            SignalDataPayload::Connected { call_id } => DataChannelEvent::Connected { call_id },
            SignalDataPayload::Accepted { call_id } => DataChannelEvent::Accepted { call_id },
            SignalDataPayload::Hangup { call_id, hangup_type, device_id } => {
                DataChannelEvent::Hangup { call_id, hangup_type, device_id }
            }
            SignalDataPayload::SenderStatus {
                call_id,
                video_enabled,
                screen_sharing,
                audio_enabled,
            } => DataChannelEvent::SenderStatus {
                call_id,
                video_enabled,
                screen_sharing,
                audio_enabled,
            },
            SignalDataPayload::ReceiverStatus { call_id, max_bitrate_bps } => {
                DataChannelEvent::ReceiverStatus { call_id, max_bitrate_bps }
            }
        };
        self.push_event(ev);
    }

    /// Pop the next queued event.
    pub fn pop(&mut self) -> Option<DataChannelEvent> {
        self.events.pop_front()
    }
}

/// Pack a [`DataChannelEvent`] into a compact big-endian JNI byte array:
/// - `1` = `ChannelOpen` (1 byte)
/// - `2` + `[call_id: u64 BE]` = `Connected`
/// - `3` + `[call_id: u64 BE]` = `Accepted`
/// - `4` + `[call_id: u64 BE][type: u8][device_id: u32 BE]` = `Hangup`
/// - `5` + `[call_id: u64 BE][flags: u8]` = `SenderStatus`
///   (`bit0=video`, `bit1=screen`, `bit2=has_audio`, `bit3=audio`)
/// - `6` + `[call_id: u64 BE][max_bitrate_bps: u64 BE]` = `ReceiverStatus`
/// - `7` = `ChannelClosed`
#[must_use]
pub fn pack_dc_event(ev: &DataChannelEvent) -> Vec<u8> {
    match ev {
        DataChannelEvent::ChannelOpen => vec![1],
        DataChannelEvent::Connected { call_id } => {
            let mut out = Vec::with_capacity(9);
            out.push(2);
            out.extend_from_slice(&call_id.to_be_bytes());
            out
        }
        DataChannelEvent::Accepted { call_id } => {
            let mut out = Vec::with_capacity(9);
            out.push(3);
            out.extend_from_slice(&call_id.to_be_bytes());
            out
        }
        DataChannelEvent::Hangup { call_id, hangup_type, device_id } => {
            let mut out = Vec::with_capacity(14);
            out.push(4);
            out.extend_from_slice(&call_id.to_be_bytes());
            out.push(*hangup_type as u8);
            out.extend_from_slice(&device_id.to_be_bytes());
            out
        }
        DataChannelEvent::SenderStatus {
            call_id,
            video_enabled,
            screen_sharing,
            audio_enabled,
        } => {
            let mut flags = 0u8;
            if *video_enabled {
                flags |= 0x01;
            }
            if *screen_sharing {
                flags |= 0x02;
            }
            if let Some(a) = audio_enabled {
                flags |= 0x04;
                if *a {
                    flags |= 0x08;
                }
            }
            let mut out = Vec::with_capacity(10);
            out.push(5);
            out.extend_from_slice(&call_id.to_be_bytes());
            out.push(flags);
            out
        }
        DataChannelEvent::ReceiverStatus { call_id, max_bitrate_bps } => {
            let mut out = Vec::with_capacity(17);
            out.push(6);
            out.extend_from_slice(&call_id.to_be_bytes());
            out.extend_from_slice(&max_bitrate_bps.to_be_bytes());
            out
        }
        DataChannelEvent::ChannelClosed => vec![7],
    }
}

/// Unpack a JNI-encoded [`DataChannelEvent`] back into structured form, or `None` if malformed.
#[must_use]
pub fn unpack_dc_event(buf: &[u8]) -> Option<DataChannelEvent> {
    match *buf.first()? {
        1 => Some(DataChannelEvent::ChannelOpen),
        2 => {
            let id: [u8; 8] = buf.get(1..9)?.try_into().ok()?;
            Some(DataChannelEvent::Connected { call_id: u64::from_be_bytes(id) })
        }
        3 => {
            let id: [u8; 8] = buf.get(1..9)?.try_into().ok()?;
            Some(DataChannelEvent::Accepted { call_id: u64::from_be_bytes(id) })
        }
        4 => {
            let id: [u8; 8] = buf.get(1..9)?.try_into().ok()?;
            let ty = SignalHangupType::from_u8(*buf.get(9)?);
            let dev: [u8; 4] = buf.get(10..14)?.try_into().ok()?;
            Some(DataChannelEvent::Hangup {
                call_id: u64::from_be_bytes(id),
                hangup_type: ty,
                device_id: u32::from_be_bytes(dev),
            })
        }
        5 => {
            let id: [u8; 8] = buf.get(1..9)?.try_into().ok()?;
            let flags = *buf.get(9)?;
            let audio_enabled = if (flags & 0x04) != 0 { Some((flags & 0x08) != 0) } else { None };
            Some(DataChannelEvent::SenderStatus {
                call_id: u64::from_be_bytes(id),
                video_enabled: (flags & 0x01) != 0,
                screen_sharing: (flags & 0x02) != 0,
                audio_enabled,
            })
        }
        6 => {
            let id: [u8; 8] = buf.get(1..9)?.try_into().ok()?;
            let bps: [u8; 8] = buf.get(9..17)?.try_into().ok()?;
            Some(DataChannelEvent::ReceiverStatus {
                call_id: u64::from_be_bytes(id),
                max_bitrate_bps: u64::from_be_bytes(bps),
            })
        }
        7 => Some(DataChannelEvent::ChannelClosed),
        _ => None,
    }
}

fn decode_id_only(bytes: &[u8]) -> Result<u64, String> {
    let mut pos = 0usize;
    let mut id = 0u64;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        if field_num == 1 && wire_type == 0 {
            id = read_varint(bytes, &mut pos)?;
        } else {
            skip_field(bytes, &mut pos, wire_type)?;
        }
    }
    Ok(id)
}

fn decode_hangup(bytes: &[u8]) -> Result<SignalDataPayload, String> {
    let mut pos = 0usize;
    let mut call_id = 0u64;
    let mut hangup_type = SignalHangupType::Normal;
    let mut device_id = 0u32;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (1, 0) => call_id = read_varint(bytes, &mut pos)?,
            (2, 0) => {
                let raw = read_varint(bytes, &mut pos)?;
                hangup_type = SignalHangupType::from_u8(u8::try_from(raw).unwrap_or(0));
            }
            (3, 0) => {
                let raw = read_varint(bytes, &mut pos)?;
                device_id = u32::try_from(raw).unwrap_or(0);
            }
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    Ok(SignalDataPayload::Hangup { call_id, hangup_type, device_id })
}

fn decode_sender_status(bytes: &[u8]) -> Result<SignalDataPayload, String> {
    let mut pos = 0usize;
    let mut call_id = 0u64;
    let mut video_enabled = false;
    let mut screen_sharing = false;
    let mut audio_enabled = None;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (1, 0) => call_id = read_varint(bytes, &mut pos)?,
            (2, 0) => video_enabled = read_varint(bytes, &mut pos)? != 0,
            (3, 0) => screen_sharing = read_varint(bytes, &mut pos)? != 0,
            (4, 0) => audio_enabled = Some(read_varint(bytes, &mut pos)? != 0),
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    Ok(SignalDataPayload::SenderStatus { call_id, video_enabled, screen_sharing, audio_enabled })
}

fn decode_receiver_status(bytes: &[u8]) -> Result<SignalDataPayload, String> {
    let mut pos = 0usize;
    let mut call_id = 0u64;
    let mut max_bitrate_bps = 0u64;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (1, 0) => call_id = read_varint(bytes, &mut pos)?,
            (2, 0) => max_bitrate_bps = read_varint(bytes, &mut pos)?,
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    Ok(SignalDataPayload::ReceiverStatus { call_id, max_bitrate_bps })
}
