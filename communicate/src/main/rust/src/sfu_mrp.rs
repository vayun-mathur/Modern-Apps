#![forbid(unsafe_code)]
//! Signal Group Call **MRP (Message Reliability Protocol)** state machine over RTP data packets
//! (`LAYER_DATA`) and re-exports of `group_call.proto` wire codecs (`sfu_mrp_wire`).

use std::collections::BTreeMap;
use std::time::{Duration, Instant};

pub use crate::sfu_mrp_wire::{
    decode_device_to_device, decode_device_to_sfu, decode_sfu_to_device, encode_device_to_device,
    encode_device_to_sfu, encode_sfu_to_device, DeviceToDeviceBody, DeviceToDeviceMessage,
    DeviceToSfuMessage, SfuToDeviceMessage,
};

const INITIAL_SEQNUM: u64 = 1;
const MAX_WINDOW: usize = 64;
const MAX_MERGE_PACKETS: u32 = 32;
const INITIAL_RETRY_MS: u64 = 50;
const MAX_RETRY_MS: u64 = 1_000;

/// Wire `group_call.MRPHeader` protobuf message.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct MrpHeader {
    /// Sender sequence number (`>= 1`).
    pub seqnum: Option<u64>,
    /// Receiver cumulative ACK: next expected sequence number.
    pub ack_num: Option<u64>,
    /// Total number of fragments in a multi-packet message (present on first fragment).
    pub num_packets: Option<u32>,
}

#[derive(Debug, Clone)]
struct PendingSend {
    payload: Vec<u8>,
    next_send_at: Instant,
    attempts: u16,
}

/// Clean MRP reliable stream over unreliable RTP data packets.
#[derive(Debug)]
pub struct MrpStream {
    next_send_seq: u64,
    next_recv_seq: u64,
    needs_ack: bool,
    send_window: BTreeMap<u64, PendingSend>,
    recv_window: BTreeMap<u64, (Option<u32>, Vec<u8>)>,
    merge_buf: Vec<u8>,
    merge_remaining: u32,
}

impl Default for MrpStream {
    fn default() -> Self {
        Self::new()
    }
}

impl MrpStream {
    /// Construct a new MRP stream starting at sequence number `1`.
    #[must_use]
    pub fn new() -> Self {
        Self {
            next_send_seq: INITIAL_SEQNUM,
            next_recv_seq: INITIAL_SEQNUM,
            needs_ack: false,
            send_window: BTreeMap::new(),
            recv_window: BTreeMap::new(),
            merge_buf: Vec::new(),
            merge_remaining: 0,
        }
    }

    /// Queue a reliable payload for transmission and retransmission until acknowledged.
    pub fn enqueue_send(&mut self, payload: Vec<u8>, now: Instant) -> Result<u64, String> {
        if self.send_window.len() >= MAX_WINDOW {
            return Err("MRP send window full".to_owned());
        }
        let seq = self.next_send_seq;
        self.next_send_seq = self.next_send_seq.saturating_add(1);
        let _ =
            self.send_window.insert(seq, PendingSend { payload, next_send_at: now, attempts: 0 });
        Ok(seq)
    }

    /// Poll all packets due for initial transmission or exponential-backoff retransmission at `now`.
    pub fn poll_transmits(&mut self, now: Instant) -> Vec<(MrpHeader, Vec<u8>)> {
        let mut out = Vec::new();
        for (&seq, entry) in &mut self.send_window {
            if now >= entry.next_send_at {
                let shift = u32::from(entry.attempts.min(5));
                let backoff_ms = INITIAL_RETRY_MS.saturating_mul(1u64 << shift).min(MAX_RETRY_MS);
                entry.attempts = entry.attempts.saturating_add(1);
                entry.next_send_at = now + Duration::from_millis(backoff_ms);
                out.push((
                    MrpHeader { seqnum: Some(seq), ack_num: None, num_packets: None },
                    entry.payload.clone(),
                ));
            }
        }
        out
    }

    /// Process an inbound MRP packet (ACK and/or sequenced data) and return ready in-order payloads.
    pub fn receive(
        &mut self,
        header: &MrpHeader,
        payload: Vec<u8>,
    ) -> Result<Vec<Vec<u8>>, String> {
        if let Some(ack) = header.ack_num {
            self.send_window.retain(|&seq, _| seq >= ack);
        }
        let Some(seq) = header.seqnum else {
            return Ok(Vec::new());
        };
        if seq < self.next_recv_seq {
            self.needs_ack = true;
            return Ok(Vec::new());
        }
        if seq >= self.next_recv_seq.saturating_add(MAX_WINDOW as u64) {
            return Err("MRP receive window exceeded".to_owned());
        }
        if let Some(n) = header.num_packets {
            if n == 0 || n > MAX_MERGE_PACKETS {
                return Err("invalid MRP num_packets".to_owned());
            }
        }
        let _ = self.recv_window.entry(seq).or_insert((header.num_packets, payload));
        self.needs_ack = true;

        let mut delivered = Vec::new();
        while let Some((num_packets, data)) = self.recv_window.remove(&self.next_recv_seq) {
            self.next_recv_seq = self.next_recv_seq.saturating_add(1);
            if self.merge_remaining > 0 {
                self.merge_buf.extend_from_slice(&data);
                self.merge_remaining -= 1;
                if self.merge_remaining == 0 {
                    delivered.push(std::mem::take(&mut self.merge_buf));
                }
            } else if let Some(total) = num_packets.filter(|&n| n > 1) {
                self.merge_buf = data;
                self.merge_remaining = total - 1;
            } else {
                delivered.push(data);
            }
        }
        Ok(delivered)
    }

    /// Take a pending cumulative ACK header if inbound sequenced packets arrived since last ACK.
    pub fn take_ack(&mut self) -> Option<MrpHeader> {
        if !self.needs_ack {
            return None;
        }
        self.needs_ack = false;
        Some(MrpHeader { seqnum: None, ack_num: Some(self.next_recv_seq), num_packets: None })
    }

    /// Number of unacknowledged outgoing packets currently in the retransmission window.
    #[must_use]
    pub fn pending_unacked_count(&self) -> usize {
        self.send_window.len()
    }

    /// Next sequence number expected from the peer.
    #[must_use]
    pub const fn next_expected_seq(&self) -> u64 {
        self.next_recv_seq
    }
}
