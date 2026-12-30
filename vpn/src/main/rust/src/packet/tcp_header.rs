// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at https://mozilla.org/MPL/2.0/.
//
// This file incorporates work covered by the following copyright and
// permission notice:
//
//   Copyright (c) Mullvad VPN AB. All rights reserved.
//
// SPDX-License-Identifier: MPL-2.0

use std::fmt;

use crate::packet::util::{read_u16_be, read_u32_be, read_u8, write_slice};
use crate::packet::DecodeError;

/// A TCP header.
#[derive(Clone, Copy, PartialEq, Eq, Default)]
pub struct TcpHeader {
    /// TCP source port.
    pub source_port: u16,
    /// TCP destination port.
    pub destination_port: u16,
    /// Sequence number.
    pub seq_num: u32,
    /// Acknowledgement number.
    pub ack_num: u32,
    /// Offset to the payload.
    pub data_offset: TcpDataOffset,
    /// TCP flags.
    pub flags: TcpFlags,
    /// Receive window size.
    pub window: u16,
    /// TCP checksum.
    pub checksum: u16,
    /// Urgent pointer.
    pub urgent_pointer: u16,
}

/// Pure-Rust TCP flags bitmask (`cwr | ece | urg | ack | psh | rst | syn | fin` from MSB to LSB).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct TcpFlags(pub u8);

impl TcpFlags {
    const CWR: u8 = 1 << 7;
    const ECE: u8 = 1 << 6;
    const URG: u8 = 1 << 5;
    const ACK: u8 = 1 << 4;
    const PSH: u8 = 1 << 3;
    const RST: u8 = 1 << 2;
    const SYN: u8 = 1 << 1;
    const FIN: u8 = 1 << 0;

    /// Construct zeroed flags.
    pub const fn new() -> Self {
        Self(0)
    }

    /// Wrap raw wire bits.
    pub const fn from_bits(bits: u8) -> Self {
        Self(bits)
    }

    /// Return raw wire bits.
    pub const fn into_bits(self) -> u8 {
        self.0
    }

    const fn get_bit(self, mask: u8) -> bool {
        (self.0 & mask) != 0
    }

    const fn set_bit(&mut self, mask: u8, value: bool) {
        if value {
            self.0 |= mask;
        } else {
            self.0 &= !mask;
        }
    }

    pub const fn cwr(self) -> bool {
        self.get_bit(Self::CWR)
    }
    pub const fn ece(self) -> bool {
        self.get_bit(Self::ECE)
    }
    pub const fn urg(self) -> bool {
        self.get_bit(Self::URG)
    }
    pub const fn ack(self) -> bool {
        self.get_bit(Self::ACK)
    }
    pub const fn psh(self) -> bool {
        self.get_bit(Self::PSH)
    }
    pub const fn rst(self) -> bool {
        self.get_bit(Self::RST)
    }
    pub const fn syn(self) -> bool {
        self.get_bit(Self::SYN)
    }
    pub const fn fin(self) -> bool {
        self.get_bit(Self::FIN)
    }

    pub const fn set_cwr(&mut self, v: bool) {
        self.set_bit(Self::CWR, v);
    }
    pub const fn set_ece(&mut self, v: bool) {
        self.set_bit(Self::ECE, v);
    }
    pub const fn set_urg(&mut self, v: bool) {
        self.set_bit(Self::URG, v);
    }
    pub const fn set_ack(&mut self, v: bool) {
        self.set_bit(Self::ACK, v);
    }
    pub const fn set_psh(&mut self, v: bool) {
        self.set_bit(Self::PSH, v);
    }
    pub const fn set_rst(&mut self, v: bool) {
        self.set_bit(Self::RST, v);
    }
    pub const fn set_syn(&mut self, v: bool) {
        self.set_bit(Self::SYN, v);
    }
    pub const fn set_fin(&mut self, v: bool) {
        self.set_bit(Self::FIN, v);
    }
}

/// Pure-Rust TCP data offset byte (high 4 bits = data offset in 32-bit words, low 4 bits reserved).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct TcpDataOffset(pub u8);

impl TcpDataOffset {
    /// Construct a zeroed data offset byte.
    pub const fn new() -> Self {
        Self(0)
    }

    /// Wrap raw wire bits.
    pub const fn from_bits(bits: u8) -> Self {
        Self(bits)
    }

    /// Return raw wire bits.
    pub const fn into_bits(self) -> u8 {
        self.0
    }

    /// Offset in 32-bit words from the start of [`TcpHeader`] to the payload (minimum 5).
    pub const fn data_offset(self) -> u8 {
        self.0 >> 4
    }

    /// Return a copy with the 4-bit data offset set.
    pub const fn with_data_offset(self, offset: u8) -> Self {
        Self((self.0 & 0x0F) | ((offset & 0x0F) << 4))
    }

    /// Set `data_offset` to `5`, meaning no TCP options.
    pub const fn no_options() -> Self {
        Self::new().with_data_offset(5)
    }
}

impl TcpHeader {
    /// Length of a [`TcpHeader`], not including TCP options.
    pub const LEN: usize = 20;
    /// Byte offset of the `checksum` field within a TCP header.
    pub const CHECKSUM_OFFSET: usize = 16;

    /// Parse a [`TcpHeader`] from the leading 20 bytes of `bytes`.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        Ok(Self {
            source_port: read_u16_be(bytes, 0).ok_or(DecodeError::InvalidSourceSize)?,
            destination_port: read_u16_be(bytes, 2).ok_or(DecodeError::InvalidSourceSize)?,
            seq_num: read_u32_be(bytes, 4).ok_or(DecodeError::InvalidSourceSize)?,
            ack_num: read_u32_be(bytes, 8).ok_or(DecodeError::InvalidSourceSize)?,
            data_offset: TcpDataOffset::from_bits(
                read_u8(bytes, 12).ok_or(DecodeError::InvalidSourceSize)?,
            ),
            flags: TcpFlags::from_bits(read_u8(bytes, 13).ok_or(DecodeError::InvalidSourceSize)?),
            window: read_u16_be(bytes, 14).ok_or(DecodeError::InvalidSourceSize)?,
            checksum: read_u16_be(bytes, 16).ok_or(DecodeError::InvalidSourceSize)?,
            urgent_pointer: read_u16_be(bytes, 18).ok_or(DecodeError::InvalidSourceSize)?,
        })
    }

    /// Serialize to 20 big-endian wire bytes.
    pub const fn to_bytes(self) -> [u8; Self::LEN] {
        let [sp0, sp1] = self.source_port.to_be_bytes();
        let [dp0, dp1] = self.destination_port.to_be_bytes();
        let [s0, s1, s2, s3] = self.seq_num.to_be_bytes();
        let [a0, a1, a2, a3] = self.ack_num.to_be_bytes();
        let [w0, w1] = self.window.to_be_bytes();
        let [c0, c1] = self.checksum.to_be_bytes();
        let [u0, u1] = self.urgent_pointer.to_be_bytes();
        [
            sp0,
            sp1,
            dp0,
            dp1,
            s0,
            s1,
            s2,
            s3,
            a0,
            a1,
            a2,
            a3,
            self.data_offset.into_bits(),
            self.flags.into_bits(),
            w0,
            w1,
            c0,
            c1,
            u0,
            u1,
        ]
    }

    /// Write this header into the leading 20 bytes of `dst`.
    pub fn write_to(&self, dst: &mut [u8]) -> Result<(), DecodeError> {
        write_slice(dst, 0, &self.to_bytes()).ok_or(DecodeError::InvalidSourceSize)
    }

    pub const fn fin(&self) -> bool {
        self.flags.fin()
    }
    pub const fn syn(&self) -> bool {
        self.flags.syn()
    }
    pub const fn rst(&self) -> bool {
        self.flags.rst()
    }
    pub const fn psh(&self) -> bool {
        self.flags.psh()
    }
    pub const fn ack(&self) -> bool {
        self.flags.ack()
    }
    pub const fn urg(&self) -> bool {
        self.flags.urg()
    }
    pub const fn ece(&self) -> bool {
        self.flags.ece()
    }
    pub const fn cwr(&self) -> bool {
        self.flags.cwr()
    }

    pub const fn set_fin(&mut self, value: bool) {
        self.flags.set_fin(value);
    }
    pub const fn set_syn(&mut self, value: bool) {
        self.flags.set_syn(value);
    }
    pub const fn set_rst(&mut self, value: bool) {
        self.flags.set_rst(value);
    }
    pub const fn set_psh(&mut self, value: bool) {
        self.flags.set_psh(value);
    }
    pub const fn set_ack(&mut self, value: bool) {
        self.flags.set_ack(value);
    }
    pub const fn set_urg(&mut self, value: bool) {
        self.flags.set_urg(value);
    }
    pub const fn set_ece(&mut self, value: bool) {
        self.flags.set_ece(value);
    }
    pub const fn set_cwr(&mut self, value: bool) {
        self.flags.set_cwr(value);
    }

    /// Payload offset in 32-bit words.
    pub const fn data_offset(&self) -> u8 {
        self.data_offset.data_offset()
    }
}

impl fmt::Debug for TcpHeader {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("TcpHeader")
            .field("source_port", &self.source_port)
            .field("destination_port", &self.destination_port)
            .field("seq_num", &self.seq_num)
            .field("ack_num", &self.ack_num)
            .field("fin", &self.fin())
            .field("syn", &self.syn())
            .field("rst", &self.rst())
            .field("psh", &self.psh())
            .field("ack", &self.ack())
            .field("urg", &self.urg())
            .field("ece", &self.ece())
            .field("cwr", &self.cwr())
            .field("data_offset", &self.data_offset())
            .field("window", &self.window)
            .field("checksum", &self.checksum)
            .field("urgent_pointer", &self.urgent_pointer)
            .finish()
    }
}
