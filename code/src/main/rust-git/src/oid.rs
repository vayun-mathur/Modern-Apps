//! Git object identifiers (20-byte SHA-1 digests) and a pure-Rust RFC 3174 SHA-1 hasher.

use std::fmt;

use crate::error::{GitError, GitResult};

/// A 20-byte SHA-1 Git object identifier.
#[derive(Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub struct Oid([u8; 20]);

impl Oid {
    /// The all-zero object id used for unborn/deleted refs in Git protocols.
    pub const ZERO: Self = Self([0u8; 20]);

    /// Constructs an [`Oid`] from a 20-byte raw array.
    pub const fn from_bytes(bytes: [u8; 20]) -> Self {
        Self(bytes)
    }

    /// Constructs an [`Oid`] from a 20-byte slice.
    pub fn from_slice(slice: &[u8]) -> GitResult<Self> {
        let arr: [u8; 20] = slice
            .try_into()
            .map_err(|_| GitError::state(format!("expected 20-byte OID, got {}", slice.len())))?;
        Ok(Self(arr))
    }

    /// Parses a 40-character hexadecimal SHA-1 string into an [`Oid`].
    pub fn from_hex(hex: &str) -> GitResult<Self> {
        let trimmed = hex.trim();
        let bytes = trimmed.as_bytes();
        if bytes.len() != 40 {
            return Err(GitError::state(format!("invalid OID hex length: {}", bytes.len())));
        }
        let mut out = [0u8; 20];
        for (i, slot) in out.iter_mut().enumerate() {
            let hi = hex_nibble(*bytes.get(i * 2).ok_or_else(|| GitError::state("short hex"))?)?;
            let lo =
                hex_nibble(*bytes.get(i * 2 + 1).ok_or_else(|| GitError::state("short hex"))?)?;
            *slot = (hi << 4) | lo;
        }
        Ok(Self(out))
    }

    /// Returns the raw 20-byte digest.
    pub const fn as_bytes(&self) -> &[u8; 20] {
        &self.0
    }

    /// Returns true if this is [`Oid::ZERO`].
    pub fn is_zero(&self) -> bool {
        *self == Self::ZERO
    }

    /// Encodes the digest as a 40-character lowercase hex string.
    pub fn to_hex(self) -> String {
        const HEX: &[u8; 16] = b"0123456789abcdef";
        let mut out = String::with_capacity(40);
        for &b in &self.0 {
            let hi = usize::from(b >> 4);
            let lo = usize::from(b & 0x0f);
            if let Some(&c) = HEX.get(hi) {
                out.push(char::from(c));
            }
            if let Some(&c) = HEX.get(lo) {
                out.push(char::from(c));
            }
        }
        out
    }

    /// Returns the 7-character abbreviated lowercase hex id.
    pub fn short(&self) -> String {
        let full = self.to_hex();
        full.get(..7).unwrap_or(&full).to_string()
    }
}

impl fmt::Debug for Oid {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "Oid({})", self.to_hex())
    }
}

impl fmt::Display for Oid {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.to_hex())
    }
}

fn hex_nibble(b: u8) -> GitResult<u8> {
    match b {
        b'0'..=b'9' => Ok(b - b'0'),
        b'a'..=b'f' => Ok(b - b'a' + 10),
        b'A'..=b'F' => Ok(b - b'A' + 10),
        _ => Err(GitError::state(format!("invalid hex byte: 0x{b:02x}"))),
    }
}

/// Pure-Rust streaming SHA-1 hasher (RFC 3174).
#[derive(Clone)]
pub struct Sha1 {
    state: [u32; 5],
    buf: [u8; 64],
    buf_len: usize,
    total_len: u64,
}

impl Sha1 {
    /// Creates a new SHA-1 hasher in its RFC 3174 initial state.
    pub const fn new() -> Self {
        Self {
            state: [0x6745_2301, 0xefcd_ab89, 0x98ba_dcfe, 0x1032_5476, 0xc3d2_e1f0],
            buf: [0u8; 64],
            buf_len: 0,
            total_len: 0,
        }
    }

    /// Feeds bytes into the hasher.
    pub fn update(&mut self, mut input: &[u8]) {
        self.total_len = self.total_len.wrapping_add(input.len() as u64);

        if self.buf_len > 0 {
            let need = 64 - self.buf_len;
            if input.len() < need {
                if let Some(dst) = self.buf.get_mut(self.buf_len..self.buf_len + input.len()) {
                    dst.copy_from_slice(input);
                    self.buf_len += input.len();
                }
                return;
            }
            if let (Some(src), Some(dst)) = (input.get(..need), self.buf.get_mut(self.buf_len..64))
            {
                dst.copy_from_slice(src);
                let block = self.buf;
                self.compress(&block);
                self.buf_len = 0;
                input = input.get(need..).unwrap_or(&[]);
            }
        }

        let mut chunks = input.chunks_exact(64);
        for chunk in &mut chunks {
            if let Ok(block) = <[u8; 64]>::try_from(chunk) {
                self.compress(&block);
            }
        }

        let rem = chunks.remainder();
        if !rem.is_empty() {
            if let Some(dst) = self.buf.get_mut(..rem.len()) {
                dst.copy_from_slice(rem);
                self.buf_len = rem.len();
            }
        }
    }

    /// Finalizes the digest and returns the 20-byte [`Oid`].
    pub fn finalize(mut self) -> Oid {
        let bit_len = self.total_len.wrapping_mul(8);
        self.update(&[0x80]);

        if self.buf_len > 56 {
            let zeros = [0u8; 64];
            if let Some(pad) = zeros.get(..64 - self.buf_len) {
                self.update(pad);
            }
        }
        let zeros = [0u8; 56];
        if let Some(pad) = zeros.get(..56 - self.buf_len) {
            self.update(pad);
        }
        self.update(&bit_len.to_be_bytes());

        let mut out = [0u8; 20];
        for (i, &word) in self.state.iter().enumerate() {
            if let Some(slot) = out.get_mut(i * 4..i * 4 + 4) {
                slot.copy_from_slice(&word.to_be_bytes());
            }
        }
        Oid(out)
    }

    fn compress(&mut self, block: &[u8; 64]) {
        let mut w = [0u32; 80];
        for (i, chunk) in block.chunks_exact(4).enumerate() {
            if let (Ok(arr), Some(slot)) = (<[u8; 4]>::try_from(chunk), w.get_mut(i)) {
                *slot = u32::from_be_bytes(arr);
            }
        }
        for i in 16..80 {
            let v = w.get(i - 3).copied().unwrap_or(0)
                ^ w.get(i - 8).copied().unwrap_or(0)
                ^ w.get(i - 14).copied().unwrap_or(0)
                ^ w.get(i - 16).copied().unwrap_or(0);
            if let Some(slot) = w.get_mut(i) {
                *slot = v.rotate_left(1);
            }
        }

        let mut a = self.state[0];
        let mut b = self.state[1];
        let mut c = self.state[2];
        let mut d = self.state[3];
        let mut e = self.state[4];

        for (i, &wi) in w.iter().enumerate() {
            let (f, k) = match i {
                0..=19 => ((b & c) | ((!b) & d), 0x5a82_7999u32),
                20..=39 => (b ^ c ^ d, 0x6ed9_eba1u32),
                40..=59 => ((b & c) | (b & d) | (c & d), 0x8f1b_bcdc_u32),
                _ => (b ^ c ^ d, 0xca62_c1d6u32),
            };
            let temp =
                a.rotate_left(5).wrapping_add(f).wrapping_add(e).wrapping_add(k).wrapping_add(wi);
            e = d;
            d = c;
            c = b.rotate_left(30);
            b = a;
            a = temp;
        }

        self.state[0] = self.state[0].wrapping_add(a);
        self.state[1] = self.state[1].wrapping_add(b);
        self.state[2] = self.state[2].wrapping_add(c);
        self.state[3] = self.state[3].wrapping_add(d);
        self.state[4] = self.state[4].wrapping_add(e);
    }
}

impl Default for Sha1 {
    fn default() -> Self {
        Self::new()
    }
}

/// Computes the SHA-1 digest of `data`.
pub fn sha1_bytes(data: &[u8]) -> Oid {
    let mut h = Sha1::new();
    h.update(data);
    h.finalize()
}

/// Computes the Git object id for `<kind> <len>\0<data>`.
pub fn hash_git_object(kind_str: &str, data: &[u8]) -> Oid {
    let header = format!("{kind_str} {}\0", data.len());
    let mut h = Sha1::new();
    h.update(header.as_bytes());
    h.update(data);
    h.finalize()
}
