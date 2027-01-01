#![forbid(unsafe_code)]
//! Per-frame E2EE media encryption for Signal Group Calls (AES-256-GCM ratcheting sender keys).

use std::collections::HashMap;

use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Nonce};
use hkdf::Hkdf;
use sha2::Sha256;

use crate::sfu_proto::DemuxId;

const FRAME_RATCHET_INFO: &[u8] = b"SignalGroupFrameRatchet";
const FRAME_AEAD_INFO: &[u8] = b"SignalGroupFrameAes256Gcm";
const GCM_TAG_LEN: usize = 16;
const FRAME_HEADER_MARKER: u8 = 0x80;
const MAX_RECEIVER_STATES: usize = 5;
const MAX_RATCHET_ADVANCE_STEPS: u8 = 32;

/// 32-byte per-participant E2EE media secret.
pub type MediaSecret = [u8; 32];
/// 8-bit sender key ratchet generation (`key_id`).
pub type RatchetCounter = u8;
/// Monotonic 64-bit per-sender frame counter.
pub type FrameCounter = u64;

#[derive(Clone)]
struct DerivedFrameKey {
    ratchet_counter: RatchetCounter,
    secret: MediaSecret,
    cipher: Aes256Gcm,
    base_nonce: [u8; 12],
}

impl DerivedFrameKey {
    fn new(ratchet_counter: RatchetCounter, secret: MediaSecret) -> Self {
        let mut okm = [0u8; 44];
        let hk = Hkdf::<Sha256>::new(None, &secret);
        let _ = hk.expand(FRAME_AEAD_INFO, &mut okm);
        let mut key = [0u8; 32];
        let mut base_nonce = [0u8; 12];
        key.copy_from_slice(&okm[0..32]);
        base_nonce.copy_from_slice(&okm[32..44]);
        Self { ratchet_counter, secret, cipher: Aes256Gcm::new(&key.into()), base_nonce }
    }

    fn advance(&self) -> Self {
        let mut next = [0u8; 32];
        let hk = Hkdf::<Sha256>::new(None, &self.secret);
        let _ = hk.expand(FRAME_RATCHET_INFO, &mut next);
        Self::new(self.ratchet_counter.wrapping_add(1), next)
    }

    fn nonce_for(&self, frame_counter: FrameCounter) -> [u8; 12] {
        let mut mask = [0u8; 12];
        mask[4..12].copy_from_slice(&frame_counter.to_be_bytes());
        let mut n = self.base_nonce;
        for (o, m) in n.iter_mut().zip(mask) {
            *o ^= m;
        }
        n
    }
}

/// Per-frame E2EE media encryption context (AES-256-GCM + ratcheting sender keys).
///
/// Wire format:
/// `[flags: u8 (0x80 | ctr_len)] [key_id (ratchet_counter): u8] [frame_counter: ctr_len B BE]
///  [ciphertext] [16-byte GCM tag]`
/// with AAD = `header_bytes || sender_demux_id.to_be_bytes()`.
pub struct FrameCryptoContext {
    local_demux_id: DemuxId,
    sender: DerivedFrameKey,
    next_frame_counter: FrameCounter,
    receivers: HashMap<DemuxId, Vec<DerivedFrameKey>>,
}

impl FrameCryptoContext {
    /// Create a fresh frame crypto context for `local_demux_id` with `initial_secret`.
    #[must_use]
    pub fn new(local_demux_id: DemuxId, initial_secret: MediaSecret) -> Self {
        Self {
            local_demux_id,
            sender: DerivedFrameKey::new(0, initial_secret),
            next_frame_counter: 1,
            receivers: HashMap::new(),
        }
    }

    /// Current `(ratchet_counter, secret)` to distribute to participants.
    #[must_use]
    pub fn send_state(&self) -> (RatchetCounter, MediaSecret) {
        (self.sender.ratchet_counter, self.sender.secret)
    }

    /// Ratchet local send key forward (on new member join).
    pub fn advance_send_ratchet(&mut self) -> (RatchetCounter, MediaSecret) {
        self.sender = self.sender.advance();
        self.send_state()
    }

    /// Replace local send key with a fresh secret (on member leave, for post-compromise security).
    pub fn reset_send_ratchet(&mut self, new_secret: MediaSecret) -> (RatchetCounter, MediaSecret) {
        self.sender = DerivedFrameKey::new(0, new_secret);
        self.next_frame_counter = self.next_frame_counter.saturating_add(1);
        self.send_state()
    }

    /// Install a remote participant's sender key `(ratchet_counter, secret)`.
    pub fn add_receive_key(
        &mut self,
        sender_demux_id: DemuxId,
        ratchet_counter: RatchetCounter,
        secret: MediaSecret,
    ) {
        let states = self.receivers.entry(sender_demux_id).or_default();
        if states.iter().any(|s| s.ratchet_counter == ratchet_counter && s.secret == secret) {
            return;
        }
        states.push(DerivedFrameKey::new(ratchet_counter, secret));
        while states.len() > MAX_RECEIVER_STATES {
            let _ = states.remove(0);
        }
    }

    /// Remove all receive keys for a departed participant.
    pub fn remove_participant(&mut self, sender_demux_id: DemuxId) {
        let _ = self.receivers.remove(&sender_demux_id);
    }

    /// Encrypt one audio/media frame payload using the active AES-256-GCM sender key.
    pub fn encrypt_frame(&mut self, plaintext: &[u8]) -> Result<Vec<u8>, String> {
        let fc = self.next_frame_counter;
        self.next_frame_counter = self.next_frame_counter.saturating_add(1);
        let ctr_bytes = encode_min_be(fc);
        let flags = FRAME_HEADER_MARKER | (ctr_bytes.len() as u8);
        let mut hdr = Vec::with_capacity(2 + ctr_bytes.len());
        hdr.push(flags);
        hdr.push(self.sender.ratchet_counter);
        hdr.extend_from_slice(&ctr_bytes);

        let aad = build_frame_aad(&hdr, self.local_demux_id);
        let nonce = Nonce::from(self.sender.nonce_for(fc));
        let ct = self
            .sender
            .cipher
            .encrypt(&nonce, Payload { msg: plaintext, aad: &aad })
            .map_err(|_| "E2EE frame AES-256-GCM encrypt failed".to_owned())?;

        let mut out = Vec::with_capacity(hdr.len() + ct.len());
        out.extend_from_slice(&hdr);
        out.extend_from_slice(&ct);
        Ok(out)
    }

    /// Decrypt one E2EE frame from `sender_demux_id` (ratcheting forward automatically if needed).
    pub fn decrypt_frame(
        &mut self,
        sender_demux_id: DemuxId,
        frame: &[u8],
    ) -> Result<Vec<u8>, String> {
        if frame.len() < 3 + GCM_TAG_LEN {
            return Err("E2EE frame too short".to_owned());
        }
        let flags = *frame.first().ok_or_else(|| "E2EE frame too short".to_owned())?;
        if (flags & FRAME_HEADER_MARKER) == 0 {
            return Err("invalid E2EE frame header marker".to_owned());
        }
        let ctr_len = usize::from(flags & 0x0F);
        if !(1..=8).contains(&ctr_len) {
            return Err("invalid E2EE frame counter length".to_owned());
        }
        let hdr_len = 2 + ctr_len;
        if frame.len() < hdr_len + GCM_TAG_LEN {
            return Err("truncated E2EE frame".to_owned());
        }
        let ratchet_counter = *frame.get(1).ok_or_else(|| "truncated E2EE frame".to_owned())?;
        let ctr_slice = frame.get(2..hdr_len).ok_or_else(|| "truncated E2EE frame".to_owned())?;
        let hdr = frame.get(..hdr_len).ok_or_else(|| "truncated E2EE frame".to_owned())?;
        let ct = frame.get(hdr_len..).ok_or_else(|| "truncated E2EE frame".to_owned())?;
        let fc = decode_min_be(ctr_slice);
        let aad = build_frame_aad(hdr, sender_demux_id);

        let states = self
            .receivers
            .get_mut(&sender_demux_id)
            .ok_or_else(|| "no E2EE receive key for participant".to_owned())?;

        for st in states.iter() {
            if st.ratchet_counter == ratchet_counter {
                let nonce = Nonce::from(st.nonce_for(fc));
                if let Ok(pt) = st.cipher.decrypt(&nonce, Payload { msg: ct, aad: &aad }) {
                    return Ok(pt);
                }
            }
        }
        for st in states.iter_mut() {
            let steps = ratchet_counter.wrapping_sub(st.ratchet_counter);
            if steps == 0 || steps > MAX_RATCHET_ADVANCE_STEPS {
                continue;
            }
            let mut probe = st.clone();
            for _ in 0..steps {
                probe = probe.advance();
            }
            let nonce = Nonce::from(probe.nonce_for(fc));
            if let Ok(pt) = probe.cipher.decrypt(&nonce, Payload { msg: ct, aad: &aad }) {
                *st = probe;
                return Ok(pt);
            }
        }
        Err("E2EE frame decryption failed (no matching key)".to_owned())
    }
}

fn build_frame_aad(hdr: &[u8], sender_demux_id: DemuxId) -> Vec<u8> {
    let mut aad = Vec::with_capacity(hdr.len() + 4);
    aad.extend_from_slice(hdr);
    aad.extend_from_slice(&sender_demux_id.to_be_bytes());
    aad
}

fn encode_min_be(v: u64) -> Vec<u8> {
    let raw = v.to_be_bytes();
    let first_nz = raw.iter().position(|&b| b != 0).unwrap_or(7);
    raw.get(first_nz..).unwrap_or(&raw).to_vec()
}

fn decode_min_be(bytes: &[u8]) -> u64 {
    let mut v = 0u64;
    for &b in bytes {
        v = (v << 8) | u64::from(b);
    }
    v
}
