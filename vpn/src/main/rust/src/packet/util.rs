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

use crate::packet::{IpNextProtocol, Ipv4Header, TcpHeader, TcpRef, UdpHeader, UdpRef};

/// Safe byte-slice read helpers (zero unsafe, zero panicking indexing).
#[inline]
pub(crate) fn read_u8(bytes: &[u8], offset: usize) -> Option<u8> {
    bytes.get(offset).copied()
}

#[inline]
pub(crate) fn read_array<const N: usize>(bytes: &[u8], offset: usize) -> Option<[u8; N]> {
    let end = offset.checked_add(N)?;
    bytes.get(offset..end)?.try_into().ok()
}

#[inline]
pub(crate) fn read_u16_be(bytes: &[u8], offset: usize) -> Option<u16> {
    read_array::<2>(bytes, offset).map(u16::from_be_bytes)
}

#[inline]
pub(crate) fn read_u32_be(bytes: &[u8], offset: usize) -> Option<u32> {
    read_array::<4>(bytes, offset).map(u32::from_be_bytes)
}

#[inline]
pub(crate) fn read_u128_be(bytes: &[u8], offset: usize) -> Option<u128> {
    read_array::<16>(bytes, offset).map(u128::from_be_bytes)
}

#[inline]
pub(crate) fn read_u32_le(bytes: &[u8], offset: usize) -> Option<u32> {
    read_array::<4>(bytes, offset).map(u32::from_le_bytes)
}

#[inline]
pub(crate) fn read_u64_le(bytes: &[u8], offset: usize) -> Option<u64> {
    read_array::<8>(bytes, offset).map(u64::from_le_bytes)
}

#[inline]
pub(crate) fn write_slice(dst: &mut [u8], offset: usize, src: &[u8]) -> Option<()> {
    let end = offset.checked_add(src.len())?;
    dst.get_mut(offset..end)?.copy_from_slice(src);
    Some(())
}

/// Trait for pseudo-headers that serialize to a fixed wire byte representation.
pub trait PseudoHeader {
    /// Fixed-size wire byte buffer.
    type Bytes: AsRef<[u8]>;

    /// Serialize this pseudo-header to big-endian wire bytes.
    fn to_bytes(&self) -> Self::Bytes;
}

/// Pseudo-header used for computing IPv4 UDP and TCP checksums.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PseudoHeaderV4 {
    /// Source IP address
    pub source: u32,
    /// Destination IP address
    pub destination: u32,
    /// Transport protocol
    pub protocol: IpNextProtocol,
    /// Transport header and payload size
    pub length: u16,
}

impl PseudoHeaderV4 {
    /// Wire length of an IPv4 pseudo-header, in bytes.
    pub const LEN: usize = 12;

    /// Create a new [`PseudoHeaderV4`] from a [`UdpRef`] datagram.
    pub fn from_udp(source: u32, destination: u32, udp: UdpRef<'_>) -> Self {
        Self::from_bytes(source, destination, IpNextProtocol::Udp, udp.as_bytes())
    }

    /// Create a new [`PseudoHeaderV4`] from a [`TcpRef`] segment.
    pub fn from_tcp(source: u32, destination: u32, tcp: TcpRef<'_>) -> Self {
        Self::from_bytes(source, destination, IpNextProtocol::Tcp, tcp.as_bytes())
    }

    /// Create a new [`PseudoHeaderV4`] from payload bytes.
    pub fn from_bytes(
        source: u32,
        destination: u32,
        protocol: IpNextProtocol,
        payload: &[u8],
    ) -> Self {
        let length = u16::try_from(payload.len()).unwrap_or(u16::MAX);
        Self { source, destination, protocol, length }
    }

    /// Serialize to 12 big-endian wire bytes.
    pub const fn to_bytes(self) -> [u8; Self::LEN] {
        let [s0, s1, s2, s3] = self.source.to_be_bytes();
        let [d0, d1, d2, d3] = self.destination.to_be_bytes();
        let [l0, l1] = self.length.to_be_bytes();
        [s0, s1, s2, s3, d0, d1, d2, d3, 0, self.protocol.as_u8(), l0, l1]
    }
}

impl PseudoHeader for PseudoHeaderV4 {
    type Bytes = [u8; Self::LEN];

    fn to_bytes(&self) -> Self::Bytes {
        PseudoHeaderV4::to_bytes(*self)
    }
}

/// Pseudo-header used for computing IPv6 UDP and TCP checksums.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct PseudoHeaderV6 {
    /// Source IP address
    pub source: u128,
    /// Destination IP address
    pub destination: u128,
    /// Transport protocol
    pub protocol: IpNextProtocol,
    /// Transport header and payload size
    pub length: u16,
}

impl PseudoHeaderV6 {
    /// Wire length of an IPv6 pseudo-header, in bytes.
    pub const LEN: usize = 36;

    /// Create a new [`PseudoHeaderV6`] from a [`UdpRef`] datagram.
    pub fn from_udp(source: u128, destination: u128, udp: UdpRef<'_>) -> Self {
        Self::from_bytes(source, destination, IpNextProtocol::Udp, udp.as_bytes())
    }

    /// Create a new [`PseudoHeaderV6`] from a [`TcpRef`] segment.
    pub fn from_tcp(source: u128, destination: u128, tcp: TcpRef<'_>) -> Self {
        Self::from_bytes(source, destination, IpNextProtocol::Tcp, tcp.as_bytes())
    }

    /// Create a new [`PseudoHeaderV6`] from payload bytes.
    pub fn from_bytes(
        source: u128,
        destination: u128,
        protocol: IpNextProtocol,
        payload: &[u8],
    ) -> Self {
        let length = u16::try_from(payload.len()).unwrap_or(u16::MAX);
        Self { source, destination, protocol, length }
    }

    /// Serialize to 36 big-endian wire bytes.
    pub fn to_bytes(self) -> [u8; Self::LEN] {
        let mut out = [0u8; Self::LEN];
        let _ = write_slice(&mut out, 0, &self.source.to_be_bytes());
        let _ = write_slice(&mut out, 16, &self.destination.to_be_bytes());
        let _ = write_slice(&mut out, 32, &[0, self.protocol.as_u8()]);
        let _ = write_slice(&mut out, 34, &self.length.to_be_bytes());
        out
    }
}

impl PseudoHeader for PseudoHeaderV6 {
    type Bytes = [u8; Self::LEN];

    fn to_bytes(&self) -> Self::Bytes {
        PseudoHeaderV6::to_bytes(*self)
    }
}

/// Compute an "Internet checksum".
pub fn checksum(payload: &[&[u8]]) -> u16 {
    let mut sum = 0;
    for p in payload {
        sum += checksum_payload(p);
    }
    finalize_csum(sum)
}

/// Compute an "Internet checksum" for IPv4.
/// This skips the checksum field, so it works even if non-zero.
pub fn checksum_ipv4_with_skip(payload: &[u8]) -> u16 {
    const SKIP_WORD: usize = Ipv4Header::CHECKSUM_OFFSET / size_of::<u16>();
    let sum = checksum_payload_with_skip(payload, SKIP_WORD);
    finalize_csum(sum)
}

/// Compute an "Internet checksum" with an additional pseudo-header and a final
/// inversion of all bits if the checksum is all zeros. This is used for UDP checksums
/// because 0 means "no checksum" in UDP + IPv4.
pub fn checksum_udp<H: PseudoHeader>(header: H, payload: &[u8]) -> u16 {
    let hdr_bytes = header.to_bytes();
    let csum = checksum(&[hdr_bytes.as_ref(), payload]);
    if csum == 0 {
        return !0;
    }
    csum
}

/// Compute a UDP Internet checksum with pseudo-header, skipping the existing UDP checksum field.
pub fn checksum_udp_with_skip<H: PseudoHeader>(pseudo_header: H, udp: UdpRef<'_>) -> u16 {
    const SKIP_INDEX: usize = UdpHeader::CHECKSUM_OFFSET / size_of::<u16>();
    let hdr_bytes = pseudo_header.to_bytes();
    let mut sum = checksum_payload(hdr_bytes.as_ref());
    sum += checksum_payload_with_skip(udp.as_bytes(), SKIP_INDEX);
    let csum = finalize_csum(sum);
    if csum == 0 {
        return !0;
    }
    csum
}

/// Compute a TCP Internet checksum with pseudo-header, skipping the existing TCP checksum field.
pub fn checksum_tcp_with_skip<H: PseudoHeader>(header: H, tcp: TcpRef<'_>) -> u16 {
    const SKIP_INDEX: usize = TcpHeader::CHECKSUM_OFFSET / size_of::<u16>();
    let hdr_bytes = header.to_bytes();
    let mut sum = checksum_payload(hdr_bytes.as_ref());
    sum += checksum_payload_with_skip(tcp.as_bytes(), SKIP_INDEX);
    finalize_csum(sum)
}

fn checksum_payload(bytes: &[u8]) -> u32 {
    let chunks = bytes.chunks_exact(2);
    let rem = chunks.remainder();
    let mut sum: u32 = chunks
        .map(|c| match c {
            [a, b] => u32::from(u16::from_be_bytes([*a, *b])),
            _ => 0,
        })
        .sum();
    if let [b] = rem {
        // Zero-pad if odd number of bytes.
        sum += u32::from(u16::from_be_bytes([*b, 0]));
    }
    sum
}

fn checksum_payload_with_skip(bytes: &[u8], skip_word_index: usize) -> u32 {
    let chunks = bytes.chunks_exact(2);
    let rem = chunks.remainder();
    let mut sum: u32 = chunks
        .enumerate()
        .filter(|(i, _)| *i != skip_word_index)
        .map(|(_, c)| match c {
            [a, b] => u32::from(u16::from_be_bytes([*a, *b])),
            _ => 0,
        })
        .sum();
    if let [b] = rem {
        // Zero-pad if odd number of bytes.
        sum += u32::from(u16::from_be_bytes([*b, 0]));
    }
    sum
}

fn finalize_csum(mut sum: u32) -> u16 {
    // Wrap overflowing bits and add back.
    while sum >> 16 != 0 {
        sum = (sum >> 16) + (sum & 0xffff);
    }
    !(sum as u16)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::packet::Ipv4Header;
    use std::net::Ipv4Addr;

    #[test]
    fn test_ipv4_header_checksum() {
        let src_ip = Ipv4Addr::new(10, 0, 0, 1);
        let dst_ip = Ipv4Addr::new(192, 168, 1, 1);
        let mut header = Ipv4Header::new_for_length(src_ip, dst_ip, IpNextProtocol::Udp, 23);
        header.header_checksum = checksum(&[&header.to_bytes()]);
        assert_eq!(header.header_checksum, 0xAF18);
        assert_eq!(checksum(&[&header.to_bytes()]), 0);
    }
}
