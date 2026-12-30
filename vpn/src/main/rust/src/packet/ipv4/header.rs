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

use std::fmt::Debug;
use std::net::Ipv4Addr;

use crate::packet::util::{read_u16_be, read_u32_be, read_u8, write_slice};
use crate::packet::{DecodeError, IpNextProtocol};

/// Pure-Rust bitfield wrapper containing the IPv4 `version` (high 4 bits) and `ihl` (low 4 bits).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Ipv4VersionIhl(pub u8);

impl Ipv4VersionIhl {
    pub const fn new() -> Self {
        Self(0)
    }

    pub const fn from_bits(bits: u8) -> Self {
        Self(bits)
    }

    pub const fn into_bits(self) -> u8 {
        self.0
    }

    /// IPv4 Internet Header Length in 32-bit words (minimum 5).
    pub const fn ihl(self) -> u8 {
        self.0 & 0x0F
    }

    /// IPv4 version nibble (must be 4).
    pub const fn version(self) -> u8 {
        self.0 >> 4
    }

    pub const fn with_ihl(self, ihl: u8) -> Self {
        Self((self.0 & 0xF0) | (ihl & 0x0F))
    }

    pub const fn with_version(self, version: u8) -> Self {
        Self((self.0 & 0x0F) | ((version & 0x0F) << 4))
    }
}

/// Pure-Rust bitfield wrapper containing IPv4 `dscp` (high 6 bits) and `ecn` (low 2 bits).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Ipv4DscpEcn(pub u8);

impl Ipv4DscpEcn {
    pub const fn new() -> Self {
        Self(0)
    }

    pub const fn from_bits(bits: u8) -> Self {
        Self(bits)
    }

    pub const fn into_bits(self) -> u8 {
        self.0
    }

    pub const fn ecn(self) -> u8 {
        self.0 & 0x03
    }

    pub const fn dscp(self) -> u8 {
        self.0 >> 2
    }

    pub const fn with_ecn(self, ecn: u8) -> Self {
        Self((self.0 & 0xFC) | (ecn & 0x03))
    }

    pub const fn with_dscp(self, dscp: u8) -> Self {
        Self((self.0 & 0x03) | ((dscp & 0x3F) << 2))
    }
}

/// Pure-Rust bitfield wrapper for IPv4 flags and 13-bit fragment offset (stored in host `u16`,
/// serialized big-endian on the wire).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Ipv4FlagsFragmentOffset(pub u16);

impl Ipv4FlagsFragmentOffset {
    const DONT_FRAGMENT: u16 = 1 << 14;
    const MORE_FRAGMENTS: u16 = 1 << 13;
    const FRAGMENT_OFFSET_MASK: u16 = 0x1FFF;

    pub const fn new() -> Self {
        Self(0)
    }

    pub const fn from_bits(bits: u16) -> Self {
        Self(bits)
    }

    pub const fn into_bits(self) -> u16 {
        self.0
    }

    pub const fn dont_fragment(self) -> bool {
        (self.0 & Self::DONT_FRAGMENT) != 0
    }

    pub const fn more_fragments(self) -> bool {
        (self.0 & Self::MORE_FRAGMENTS) != 0
    }

    pub const fn fragment_offset(self) -> u16 {
        self.0 & Self::FRAGMENT_OFFSET_MASK
    }

    pub const fn with_dont_fragment(self, value: bool) -> Self {
        if value {
            Self(self.0 | Self::DONT_FRAGMENT)
        } else {
            Self(self.0 & !Self::DONT_FRAGMENT)
        }
    }

    pub const fn with_more_fragments(self, value: bool) -> Self {
        if value {
            Self(self.0 | Self::MORE_FRAGMENTS)
        } else {
            Self(self.0 & !Self::MORE_FRAGMENTS)
        }
    }

    pub const fn with_fragment_offset(self, offset: u16) -> Self {
        Self((self.0 & !Self::FRAGMENT_OFFSET_MASK) | (offset & Self::FRAGMENT_OFFSET_MASK))
    }
}

/// An IPv4 header.
#[derive(Clone, Copy, PartialEq, Eq)]
pub struct Ipv4Header {
    /// IPv4 `version` and `ihl` fields.
    pub version_and_ihl: Ipv4VersionIhl,
    /// IPv4 `dscp` and `ecn` fields.
    pub dscp_and_ecn: Ipv4DscpEcn,
    /// Length of the IPv4 packet, including headers.
    pub total_len: u16,
    /// IPv4 `identification`.
    pub identification: u16,
    /// IPv4 bitflags and `fragment_offset` fields.
    pub flags_and_fragment_offset: Ipv4FlagsFragmentOffset,
    /// Maximum number of hops for the IPv4 packet.
    pub time_to_live: u8,
    /// Protocol of the IPv4 payload.
    pub protocol: IpNextProtocol,
    /// Checksum of the IPv4 header.
    pub header_checksum: u16,
    /// IPv4 source address (host-order bits). Use [`Ipv4Header::source`].
    pub source_address: u32,
    /// IPv4 destination address (host-order bits). Use [`Ipv4Header::destination`].
    pub destination_address: u32,
}

impl Default for Ipv4Header {
    fn default() -> Self {
        Self {
            version_and_ihl: Ipv4VersionIhl::new(),
            dscp_and_ecn: Ipv4DscpEcn::new(),
            total_len: 0,
            identification: 0,
            flags_and_fragment_offset: Ipv4FlagsFragmentOffset::new(),
            time_to_live: 0,
            protocol: IpNextProtocol::from_u8(0),
            header_checksum: 0,
            source_address: 0,
            destination_address: 0,
        }
    }
}

impl Ipv4Header {
    /// Length of an [`Ipv4Header`], in bytes.
    pub const LEN: usize = 20;
    /// Byte offset of the `header_checksum` field within an IPv4 header.
    pub const CHECKSUM_OFFSET: usize = 10;

    /// Construct an IPv4 header with reasonable defaults.
    pub const fn new(
        source: Ipv4Addr,
        destination: Ipv4Addr,
        protocol: IpNextProtocol,
        payload: &[u8],
    ) -> Self {
        Self::new_for_length(source, destination, protocol, payload.len() as u16)
    }

    /// Construct an IPv4 header with reasonable defaults and checksum initialized to `0`.
    pub const fn new_for_length(
        source: Ipv4Addr,
        destination: Ipv4Addr,
        protocol: IpNextProtocol,
        payload_len: u16,
    ) -> Self {
        let header_len = Self::LEN as u16;
        let total_len = header_len + payload_len;

        Self {
            protocol,
            version_and_ihl: Ipv4VersionIhl::new().with_version(4).with_ihl(5),
            dscp_and_ecn: Ipv4DscpEcn::new(),
            total_len,
            identification: 0,
            flags_and_fragment_offset: Ipv4FlagsFragmentOffset::new(),
            time_to_live: 64,
            source_address: u32::from_be_bytes(source.octets()),
            destination_address: u32::from_be_bytes(destination.octets()),
            header_checksum: 0,
        }
    }

    /// Parse an [`Ipv4Header`] from the leading 20 bytes of `bytes`.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        Ok(Self {
            version_and_ihl: Ipv4VersionIhl::from_bits(
                read_u8(bytes, 0).ok_or(DecodeError::InvalidSourceSize)?,
            ),
            dscp_and_ecn: Ipv4DscpEcn::from_bits(
                read_u8(bytes, 1).ok_or(DecodeError::InvalidSourceSize)?,
            ),
            total_len: read_u16_be(bytes, 2).ok_or(DecodeError::InvalidSourceSize)?,
            identification: read_u16_be(bytes, 4).ok_or(DecodeError::InvalidSourceSize)?,
            flags_and_fragment_offset: Ipv4FlagsFragmentOffset::from_bits(
                read_u16_be(bytes, 6).ok_or(DecodeError::InvalidSourceSize)?,
            ),
            time_to_live: read_u8(bytes, 8).ok_or(DecodeError::InvalidSourceSize)?,
            protocol: IpNextProtocol::from_u8(
                read_u8(bytes, 9).ok_or(DecodeError::InvalidSourceSize)?,
            ),
            header_checksum: read_u16_be(bytes, 10).ok_or(DecodeError::InvalidSourceSize)?,
            source_address: read_u32_be(bytes, 12).ok_or(DecodeError::InvalidSourceSize)?,
            destination_address: read_u32_be(bytes, 16).ok_or(DecodeError::InvalidSourceSize)?,
        })
    }

    /// Serialize to 20 big-endian wire bytes.
    pub const fn to_bytes(self) -> [u8; Self::LEN] {
        let [tl0, tl1] = self.total_len.to_be_bytes();
        let [id0, id1] = self.identification.to_be_bytes();
        let [ff0, ff1] = self.flags_and_fragment_offset.into_bits().to_be_bytes();
        let [cs0, cs1] = self.header_checksum.to_be_bytes();
        let [s0, s1, s2, s3] = self.source_address.to_be_bytes();
        let [d0, d1, d2, d3] = self.destination_address.to_be_bytes();
        [
            self.version_and_ihl.into_bits(),
            self.dscp_and_ecn.into_bits(),
            tl0,
            tl1,
            id0,
            id1,
            ff0,
            ff1,
            self.time_to_live,
            self.protocol.as_u8(),
            cs0,
            cs1,
            s0,
            s1,
            s2,
            s3,
            d0,
            d1,
            d2,
            d3,
        ]
    }

    /// Write this header into the leading 20 bytes of `dst`.
    pub fn write_to(&self, dst: &mut [u8]) -> Result<(), DecodeError> {
        write_slice(dst, 0, &self.to_bytes()).ok_or(DecodeError::InvalidSourceSize)
    }

    pub const fn version(&self) -> u8 {
        self.version_and_ihl.version()
    }

    pub const fn ihl(&self) -> u8 {
        self.version_and_ihl.ihl()
    }

    pub const fn source(&self) -> Ipv4Addr {
        Ipv4Addr::from_bits(self.source_address)
    }

    pub const fn destination(&self) -> Ipv4Addr {
        Ipv4Addr::from_bits(self.destination_address)
    }

    pub const fn next_protocol(&self) -> IpNextProtocol {
        self.protocol
    }

    pub const fn dscp(&self) -> u8 {
        self.dscp_and_ecn.dscp()
    }

    pub const fn ecn(&self) -> u8 {
        self.dscp_and_ecn.ecn()
    }

    pub const fn dont_fragment(&self) -> bool {
        self.flags_and_fragment_offset.dont_fragment()
    }

    pub const fn more_fragments(&self) -> bool {
        self.flags_and_fragment_offset.more_fragments()
    }

    pub const fn fragment_offset(&self) -> u16 {
        self.flags_and_fragment_offset.fragment_offset()
    }

    /// Compute expected header checksum.
    pub fn compute_checksum(&self) -> u16 {
        crate::packet::util::checksum_ipv4_with_skip(&self.to_bytes())
    }
}

impl Debug for Ipv4Header {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Ipv4Header")
            .field("version", &self.version())
            .field("ihl", &self.ihl())
            .field("dscp", &self.dscp())
            .field("ecn", &self.ecn())
            .field("total_len", &self.total_len)
            .field("identification", &self.identification)
            .field("dont_fragment", &self.dont_fragment())
            .field("more_fragments", &self.more_fragments())
            .field("fragment_offset", &self.fragment_offset())
            .field("time_to_live", &self.time_to_live)
            .field("protocol", &self.protocol)
            .field("header_checksum", &self.header_checksum)
            .field("source_address", &self.source())
            .field("destination_address", &self.destination())
            .finish()
    }
}
