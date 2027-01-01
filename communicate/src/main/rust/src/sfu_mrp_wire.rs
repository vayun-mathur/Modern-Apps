#![forbid(unsafe_code)]
//! Wire protobuf codecs for Signal Group Call `group_call.proto` messages
//! (`DeviceToSfu`, `SfuToDevice`, `DeviceToDevice`, `MRPHeader`).

use crate::proto_wire::{
    read_fixed32, read_len_delimited, read_tag, read_varint, skip_field, write_bytes_field,
    write_fixed32_field, write_varint_field,
};
use crate::sfu_crypto::{MediaSecret, RatchetCounter};
use crate::sfu_mrp::MrpHeader;
use crate::sfu_proto::{DemuxId, PeekDeviceInfo};

/// Outgoing `group_call.DeviceToSfu` control message.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct DeviceToSfuMessage {
    /// Optional `LeaveMessage` (field 2).
    pub leave: bool,
    /// Optional `MRPHeader` (field 8).
    pub mrp_header: Option<MrpHeader>,
    /// Optional fragmented inner content (field 9).
    pub content: Option<Vec<u8>>,
}

/// Inbound `group_call.SfuToDevice` control message.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct SfuToDeviceMessage {
    /// Active speaker `demux_id` (field 4 -> field 2).
    pub speaker_demux_id: Option<DemuxId>,
    /// Updated roster from `DeviceJoinedOrLeft.peek_info` (field 6 -> field 1).
    pub joined_or_left_devices: Option<Vec<PeekDeviceInfo>>,
    /// Active device list from `CurrentDevices.all_demux_ids` (field 7 -> field 2).
    pub current_demux_ids: Option<Vec<DemuxId>>,
    /// True if SFU sent `Removed` (field 9).
    pub removed: bool,
    /// Optional `MRPHeader` (field 11).
    pub mrp_header: Option<MrpHeader>,
    /// Optional inner content bytes (field 12).
    pub content: Option<Vec<u8>>,
}

/// Peer-to-peer `group_call.DeviceToDevice` payload over RTP data / signaling.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DeviceToDeviceBody {
    /// Per-participant E2EE sender media key distribution (field 2).
    MediaKey {
        /// Ratchet generation (`key_id`).
        ratchet_counter: RatchetCounter,
        /// 32-byte sender key secret.
        secret: MediaSecret,
        /// Sender's SFU `demux_id`.
        demux_id: DemuxId,
    },
    /// Periodic mute/video state heartbeat (field 3).
    Heartbeat {
        /// Whether sender microphone is muted.
        audio_muted: bool,
        /// Whether sender video is muted.
        video_muted: bool,
        /// Whether sender is screen-sharing.
        sharing_screen: bool,
    },
    /// Participant departure notification (field 4).
    Leaving {
        /// Leaving participant's `demux_id`.
        demux_id: DemuxId,
    },
}

/// Envelope for `group_call.DeviceToDevice`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DeviceToDeviceMessage {
    /// Group identifier bytes (field 1).
    pub group_id: Vec<u8>,
    /// Message variant.
    pub body: DeviceToDeviceBody,
}

/// Encode `group_call.DeviceToSfu`.
#[must_use]
pub fn encode_device_to_sfu(msg: &DeviceToSfuMessage) -> Vec<u8> {
    let mut out = Vec::with_capacity(48);
    if msg.leave {
        write_bytes_field(&mut out, 2, &[]);
    }
    if let Some(hdr) = &msg.mrp_header {
        let sub = encode_mrp_header(hdr);
        write_bytes_field(&mut out, 8, &sub);
    }
    if let Some(content) = &msg.content {
        write_bytes_field(&mut out, 9, content);
    }
    out
}

/// Decode `group_call.DeviceToSfu`.
pub fn decode_device_to_sfu(bytes: &[u8]) -> Result<DeviceToSfuMessage, String> {
    let mut out = DeviceToSfuMessage::default();
    let mut pos = 0usize;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (2, 2) => {
                let _ = read_len_delimited(bytes, &mut pos)?;
                out.leave = true;
            }
            (8, 2) => {
                let sub = read_len_delimited(bytes, &mut pos)?;
                out.mrp_header = Some(decode_mrp_header(sub)?);
            }
            (9, 2) => out.content = Some(read_len_delimited(bytes, &mut pos)?.to_vec()),
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    Ok(out)
}

/// Encode `group_call.SfuToDevice`.
#[must_use]
pub fn encode_sfu_to_device(msg: &SfuToDeviceMessage) -> Vec<u8> {
    let mut out = Vec::with_capacity(64);
    if let Some(spk) = msg.speaker_demux_id {
        let mut sub = Vec::with_capacity(6);
        write_fixed32_field(&mut sub, 2, spk);
        write_bytes_field(&mut out, 4, &sub);
    }
    if let Some(devices) = &msg.joined_or_left_devices {
        let mut peek = Vec::new();
        for d in devices {
            let mut di = Vec::new();
            write_fixed32_field(&mut di, 1, d.demux_id);
            if let Some(opaque) = &d.opaque_user_id {
                write_bytes_field(&mut di, 2, opaque.as_bytes());
            }
            if d.requires_svc {
                write_varint_field(&mut di, 3, 1);
            }
            write_bytes_field(&mut peek, 4, &di);
        }
        let mut djl = Vec::new();
        write_bytes_field(&mut djl, 1, &peek);
        write_bytes_field(&mut out, 6, &djl);
    }
    if let Some(ids) = &msg.current_demux_ids {
        let mut cur = Vec::with_capacity(ids.len() * 5);
        for &id in ids {
            write_fixed32_field(&mut cur, 2, id);
        }
        write_bytes_field(&mut out, 7, &cur);
    }
    if msg.removed {
        write_bytes_field(&mut out, 9, &[]);
    }
    if let Some(hdr) = &msg.mrp_header {
        let sub = encode_mrp_header(hdr);
        write_bytes_field(&mut out, 11, &sub);
    }
    if let Some(content) = &msg.content {
        write_bytes_field(&mut out, 12, content);
    }
    out
}

/// Decode `group_call.SfuToDevice`.
pub fn decode_sfu_to_device(bytes: &[u8]) -> Result<SfuToDeviceMessage, String> {
    let mut out = SfuToDeviceMessage::default();
    let mut pos = 0usize;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (4, 2) => out.speaker_demux_id = decode_speaker(read_len_delimited(bytes, &mut pos)?)?,
            (6, 2) => {
                out.joined_or_left_devices =
                    Some(decode_device_joined_or_left(read_len_delimited(bytes, &mut pos)?)?);
            }
            (7, 2) => {
                out.current_demux_ids =
                    Some(decode_current_devices(read_len_delimited(bytes, &mut pos)?)?);
            }
            (9, 2) => {
                let _ = read_len_delimited(bytes, &mut pos)?;
                out.removed = true;
            }
            (11, 2) => {
                out.mrp_header = Some(decode_mrp_header(read_len_delimited(bytes, &mut pos)?)?)
            }
            (12, 2) => out.content = Some(read_len_delimited(bytes, &mut pos)?.to_vec()),
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    Ok(out)
}

/// Encode `group_call.DeviceToDevice`.
#[must_use]
pub fn encode_device_to_device(msg: &DeviceToDeviceMessage) -> Vec<u8> {
    let mut out = Vec::with_capacity(64);
    if !msg.group_id.is_empty() {
        write_bytes_field(&mut out, 1, &msg.group_id);
    }
    match &msg.body {
        DeviceToDeviceBody::MediaKey { ratchet_counter, secret, demux_id } => {
            let mut sub = Vec::with_capacity(48);
            write_varint_field(&mut sub, 1, u64::from(*ratchet_counter));
            write_bytes_field(&mut sub, 2, secret);
            write_varint_field(&mut sub, 3, u64::from(*demux_id));
            write_bytes_field(&mut out, 2, &sub);
        }
        DeviceToDeviceBody::Heartbeat { audio_muted, video_muted, sharing_screen } => {
            let mut sub = Vec::with_capacity(12);
            write_varint_field(&mut sub, 1, u64::from(*audio_muted));
            write_varint_field(&mut sub, 2, u64::from(*video_muted));
            write_varint_field(&mut sub, 4, u64::from(*sharing_screen));
            write_bytes_field(&mut out, 3, &sub);
        }
        DeviceToDeviceBody::Leaving { demux_id } => {
            let mut sub = Vec::with_capacity(8);
            write_varint_field(&mut sub, 1, u64::from(*demux_id));
            write_bytes_field(&mut out, 4, &sub);
        }
    }
    out
}

/// Decode `group_call.DeviceToDevice`.
pub fn decode_device_to_device(bytes: &[u8]) -> Result<DeviceToDeviceMessage, String> {
    let mut group_id = Vec::new();
    let mut body = None;
    let mut pos = 0usize;
    while pos < bytes.len() {
        let (field_num, wire_type) = read_tag(bytes, &mut pos)?;
        match (field_num, wire_type) {
            (1, 2) => group_id = read_len_delimited(bytes, &mut pos)?.to_vec(),
            (2, 2) => body = Some(decode_media_key(read_len_delimited(bytes, &mut pos)?)?),
            (3, 2) => body = Some(decode_heartbeat(read_len_delimited(bytes, &mut pos)?)?),
            (4, 2) => body = Some(decode_leaving(read_len_delimited(bytes, &mut pos)?)?),
            _ => skip_field(bytes, &mut pos, wire_type)?,
        }
    }
    let body = body.ok_or_else(|| "DeviceToDevice missing body variant".to_owned())?;
    Ok(DeviceToDeviceMessage { group_id, body })
}

fn encode_mrp_header(hdr: &MrpHeader) -> Vec<u8> {
    let mut out = Vec::with_capacity(16);
    if let Some(s) = hdr.seqnum {
        write_varint_field(&mut out, 1, s);
    }
    if let Some(a) = hdr.ack_num {
        write_varint_field(&mut out, 2, a);
    }
    if let Some(n) = hdr.num_packets {
        write_varint_field(&mut out, 3, u64::from(n));
    }
    out
}

fn decode_mrp_header(bytes: &[u8]) -> Result<MrpHeader, String> {
    let mut hdr = MrpHeader::default();
    let mut pos = 0usize;
    while pos < bytes.len() {
        let (f, w) = read_tag(bytes, &mut pos)?;
        match (f, w) {
            (1, 0) => hdr.seqnum = Some(read_varint(bytes, &mut pos)?),
            (2, 0) => hdr.ack_num = Some(read_varint(bytes, &mut pos)?),
            (3, 0) => hdr.num_packets = u32::try_from(read_varint(bytes, &mut pos)?).ok(),
            _ => skip_field(bytes, &mut pos, w)?,
        }
    }
    Ok(hdr)
}

fn decode_speaker(bytes: &[u8]) -> Result<Option<DemuxId>, String> {
    let mut pos = 0usize;
    let mut id = None;
    while pos < bytes.len() {
        let (f, w) = read_tag(bytes, &mut pos)?;
        if f == 2 && w == 5 {
            id = Some(read_fixed32(bytes, &mut pos)?);
        } else {
            skip_field(bytes, &mut pos, w)?;
        }
    }
    Ok(id)
}

fn decode_device_joined_or_left(bytes: &[u8]) -> Result<Vec<PeekDeviceInfo>, String> {
    let mut pos = 0usize;
    let mut devices = Vec::new();
    while pos < bytes.len() {
        let (f, w) = read_tag(bytes, &mut pos)?;
        if f == 1 && w == 2 {
            devices = decode_peek_info_devices(read_len_delimited(bytes, &mut pos)?)?;
        } else {
            skip_field(bytes, &mut pos, w)?;
        }
    }
    Ok(devices)
}

fn decode_peek_info_devices(bytes: &[u8]) -> Result<Vec<PeekDeviceInfo>, String> {
    let mut pos = 0usize;
    let mut out = Vec::new();
    while pos < bytes.len() {
        let (f, w) = read_tag(bytes, &mut pos)?;
        if f == 4 && w == 2 {
            if let Some(d) = decode_peek_device(read_len_delimited(bytes, &mut pos)?)? {
                out.push(d);
            }
        } else {
            skip_field(bytes, &mut pos, w)?;
        }
    }
    Ok(out)
}

fn decode_peek_device(bytes: &[u8]) -> Result<Option<PeekDeviceInfo>, String> {
    let mut pos = 0usize;
    let mut demux_id = None;
    let mut opaque_user_id = None;
    let mut requires_svc = false;
    while pos < bytes.len() {
        let (f, w) = read_tag(bytes, &mut pos)?;
        match (f, w) {
            (1, 5) => demux_id = Some(read_fixed32(bytes, &mut pos)?),
            (2, 2) => {
                if let Ok(s) = std::str::from_utf8(read_len_delimited(bytes, &mut pos)?) {
                    opaque_user_id = Some(s.to_owned());
                }
            }
            (3, 0) => requires_svc = read_varint(bytes, &mut pos)? != 0,
            _ => skip_field(bytes, &mut pos, w)?,
        }
    }
    Ok(demux_id.map(|id| PeekDeviceInfo { demux_id: id, opaque_user_id, requires_svc }))
}

fn decode_current_devices(bytes: &[u8]) -> Result<Vec<DemuxId>, String> {
    let mut pos = 0usize;
    let mut ids = Vec::new();
    while pos < bytes.len() {
        let (f, w) = read_tag(bytes, &mut pos)?;
        match (f, w) {
            (2, 5) => ids.push(read_fixed32(bytes, &mut pos)?),
            (2, 2) => {
                for chunk in read_len_delimited(bytes, &mut pos)?.chunks_exact(4) {
                    if let Ok(arr) = <[u8; 4]>::try_from(chunk) {
                        ids.push(u32::from_le_bytes(arr));
                    }
                }
            }
            _ => skip_field(bytes, &mut pos, w)?,
        }
    }
    Ok(ids)
}

fn decode_media_key(bytes: &[u8]) -> Result<DeviceToDeviceBody, String> {
    let mut pos = 0usize;
    let mut ratchet_counter = 0u8;
    let mut secret: Option<MediaSecret> = None;
    let mut demux_id = 0u32;
    while pos < bytes.len() {
        let (f, w) = read_tag(bytes, &mut pos)?;
        match (f, w) {
            (1, 0) => ratchet_counter = (read_varint(bytes, &mut pos)? & 0xFF) as u8,
            (2, 2) => secret = read_len_delimited(bytes, &mut pos)?.try_into().ok(),
            (3, 0) => demux_id = u32::try_from(read_varint(bytes, &mut pos)?).unwrap_or(0),
            _ => skip_field(bytes, &mut pos, w)?,
        }
    }
    let secret = secret.ok_or_else(|| "MediaKey missing 32-byte secret".to_owned())?;
    Ok(DeviceToDeviceBody::MediaKey { ratchet_counter, secret, demux_id })
}

fn decode_heartbeat(bytes: &[u8]) -> Result<DeviceToDeviceBody, String> {
    let mut pos = 0usize;
    let mut audio_muted = false;
    let mut video_muted = true;
    let mut sharing_screen = false;
    while pos < bytes.len() {
        let (f, w) = read_tag(bytes, &mut pos)?;
        match (f, w) {
            (1, 0) => audio_muted = read_varint(bytes, &mut pos)? != 0,
            (2, 0) => video_muted = read_varint(bytes, &mut pos)? != 0,
            (4, 0) => sharing_screen = read_varint(bytes, &mut pos)? != 0,
            _ => skip_field(bytes, &mut pos, w)?,
        }
    }
    Ok(DeviceToDeviceBody::Heartbeat { audio_muted, video_muted, sharing_screen })
}

fn decode_leaving(bytes: &[u8]) -> Result<DeviceToDeviceBody, String> {
    let mut pos = 0usize;
    let mut demux_id = 0u32;
    while pos < bytes.len() {
        let (f, w) = read_tag(bytes, &mut pos)?;
        if f == 1 && w == 0 {
            demux_id = u32::try_from(read_varint(bytes, &mut pos)?).unwrap_or(0);
        } else {
            skip_field(bytes, &mut pos, w)?;
        }
    }
    Ok(DeviceToDeviceBody::Leaving { demux_id })
}
