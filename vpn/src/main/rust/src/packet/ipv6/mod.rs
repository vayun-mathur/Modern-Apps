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

use std::fmt::{self, Debug};
use std::marker::PhantomData;
use std::net::Ipv6Addr;

use crate::packet::util::{read_u128_be, read_u16_be, read_u32_be, read_u8, write_slice};
use crate::packet::{
    ByteView, ByteViewMut, DecodeError, Decoder, IpNextProtocol, PacketError, PacketKind,
    PseudoHeaderV6, Tcp, TcpDecoder, TcpMut, TcpRef, Udp, UdpDecoder, UdpMut, UdpRef,
};

/// Marker type for an IPv6 packet (`header` + `payload`).
pub struct Ipv6<Payload: ?Sized = [u8]>(PhantomData<Payload>);

/// Immutable borrowed view over an IPv6 packet.
pub struct Ipv6Ref<'a, Payload: ?Sized = [u8]> {
    bytes: &'a [u8],
    _payload: PhantomData<Payload>,
}

impl<P: ?Sized> Clone for Ipv6Ref<'_, P> {
    fn clone(&self) -> Self {
        *self
    }
}

impl<P: ?Sized> Copy for Ipv6Ref<'_, P> {}

/// Mutable borrowed view over an IPv6 packet.
pub struct Ipv6Mut<'a, Payload: ?Sized = [u8]> {
    bytes: &'a mut [u8],
    _payload: PhantomData<Payload>,
}

impl<'a, P: ?Sized> ByteView<'a> for Ipv6Ref<'a, P> {
    #[inline]
    fn as_bytes_ref(self) -> &'a [u8] {
        self.bytes
    }
}

impl<'a, P: ?Sized> ByteViewMut<'a> for Ipv6Mut<'a, P> {
    #[inline]
    fn as_bytes(&self) -> &[u8] {
        self.bytes
    }

    #[inline]
    fn into_bytes_mut(self) -> &'a mut [u8] {
        self.bytes
    }
}

impl<P: PacketKind + ?Sized> PacketKind for Ipv6<P> {
    type Ref<'a> = Ipv6Ref<'a, P>;
    type Mut<'a> = Ipv6Mut<'a, P>;
    const MIN_LEN: usize = Ipv6Header::LEN + P::MIN_LEN;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<Ipv6Ref<'_, P>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(Ipv6Ref { bytes, _payload: PhantomData })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<Ipv6Mut<'_, P>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(Ipv6Mut { bytes, _payload: PhantomData })
    }
}

impl<'a, P: ?Sized> Ipv6Ref<'a, P> {
    /// Return the full wire bytes of this IPv6 packet.
    pub fn as_bytes(&self) -> &'a [u8] {
        self.bytes
    }

    /// Decode the 40-byte IPv6 header.
    pub fn header(&self) -> Ipv6Header {
        Ipv6Header::from_bytes(self.bytes).unwrap_or_default()
    }

    /// Return the payload bytes after the 40-byte IPv6 header.
    pub fn payload_bytes(&self) -> &'a [u8] {
        self.bytes.get(Ipv6Header::LEN..).unwrap_or(&[])
    }
}

impl<'a> Ipv6Ref<'a, Udp> {
    /// View the UDP payload.
    pub fn payload(&self) -> UdpRef<'a> {
        Udp::<[u8]>::try_ref_from_bytes(self.payload_bytes())
            .unwrap_or_else(|_| UdpRef::from_unchecked_empty())
    }
}

impl<'a> Ipv6Ref<'a, Tcp> {
    /// View the TCP payload.
    pub fn payload(&self) -> TcpRef<'a> {
        Tcp::<[u8]>::try_ref_from_bytes(self.payload_bytes())
            .unwrap_or_else(|_| TcpRef::from_unchecked_empty())
    }
}

impl<P: ?Sized> Ipv6Mut<'_, P> {
    /// Borrow an immutable view of this IPv6 packet.
    pub fn as_ref_view(&self) -> Ipv6Ref<'_, P> {
        Ipv6Ref { bytes: self.bytes, _payload: PhantomData }
    }

    /// Decode the 40-byte IPv6 header.
    pub fn header(&self) -> Ipv6Header {
        Ipv6Header::from_bytes(self.bytes).unwrap_or_default()
    }

    /// Overwrite the 40-byte IPv6 header in place.
    pub fn set_header(&mut self, header: &Ipv6Header) {
        let _ = header.write_to(self.bytes);
    }

    /// Update [`Ipv6Header::payload_length`] to match real payload size.
    pub fn try_update_ip_len(&mut self) -> Result<(), PacketError> {
        let payload_len = self.bytes.len().saturating_sub(Ipv6Header::LEN);
        let payload_len: u16 =
            payload_len.try_into().map_err(|_| PacketError::Ipv6PayloadTooLarge)?;
        let _ = write_slice(self.bytes, 4, &payload_len.to_be_bytes());
        Ok(())
    }
}

impl Ipv6Mut<'_, Udp> {
    /// Mutably view the UDP payload.
    pub fn payload_mut(&mut self) -> UdpMut<'_> {
        let payload = self.bytes.get_mut(Ipv6Header::LEN..).unwrap_or(&mut []);
        Udp::<[u8]>::try_mut_from_bytes(payload).unwrap_or_else(|_| UdpMut::from_unchecked_empty())
    }
}

impl Ipv6Mut<'_, Tcp> {
    /// Mutably view the TCP payload.
    pub fn payload_mut(&mut self) -> TcpMut<'_> {
        let payload = self.bytes.get_mut(Ipv6Header::LEN..).unwrap_or(&mut []);
        Tcp::<[u8]>::try_mut_from_bytes(payload).unwrap_or_else(|_| TcpMut::from_unchecked_empty())
    }
}

impl<P: ?Sized> fmt::Debug for Ipv6Ref<'_, P> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Ipv6")
            .field("header", &self.header())
            .field("payload_len", &self.payload_bytes().len())
            .finish()
    }
}

/// Pure-Rust bitfield wrapper containing IPv6 `version` (bits 28..32), `traffic_class` (bits
/// 20..28), and `flow_label` (bits 0..20) in host `u32`, serialized big-endian on the wire.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct Ipv6VersionTrafficFlow(pub u32);

impl Ipv6VersionTrafficFlow {
    pub const fn new() -> Self {
        Self(0)
    }

    pub const fn from_bits(bits: u32) -> Self {
        Self(bits)
    }

    pub const fn into_bits(self) -> u32 {
        self.0
    }

    /// 20-bit IPv6 flow label.
    pub const fn flow_label(self) -> u32 {
        self.0 & 0x000F_FFFF
    }

    /// 8-bit IPv6 traffic class.
    pub const fn traffic_class(self) -> u8 {
        ((self.0 >> 20) & 0xFF) as u8
    }

    /// 4-bit IPv6 version (must be 6).
    pub const fn version(self) -> u8 {
        (self.0 >> 28) as u8
    }

    pub const fn with_version(self, version: u8) -> Self {
        Self((self.0 & 0x0FFF_FFFF) | (((version & 0x0F) as u32) << 28))
    }

    pub const fn with_traffic_class(self, tc: u8) -> Self {
        Self((self.0 & 0xF00F_FFFF) | ((tc as u32) << 20))
    }

    pub const fn with_flow_label(self, flow: u32) -> Self {
        Self((self.0 & 0xFFF0_0000) | (flow & 0x000F_FFFF))
    }

    pub const fn set_version(&mut self, version: u8) {
        *self = self.with_version(version);
    }

    pub const fn set_traffic_class(&mut self, tc: u8) {
        *self = self.with_traffic_class(tc);
    }

    pub const fn set_flow_label(&mut self, flow: u32) {
        *self = self.with_flow_label(flow);
    }
}

/// An IPv6 header.
#[derive(Clone, Copy, PartialEq, Eq)]
pub struct Ipv6Header {
    /// IPv6 `flow_label`, `traffic_class` and `version` fields.
    pub version_traffic_flow: Ipv6VersionTrafficFlow,
    /// Length of the IPv6 payload.
    pub payload_length: u16,
    /// Protocol of the IPv6 payload.
    pub next_header: IpNextProtocol,
    /// Maximum number of hops for the IPv6 packet.
    pub hop_limit: u8,
    /// IPv6 source address (host-order bits).
    pub source_address: u128,
    /// IPv6 destination address (host-order bits).
    pub destination_address: u128,
}

impl Default for Ipv6Header {
    fn default() -> Self {
        Self {
            version_traffic_flow: Ipv6VersionTrafficFlow::new(),
            payload_length: 0,
            next_header: IpNextProtocol::from_u8(0),
            hop_limit: 0,
            source_address: 0,
            destination_address: 0,
        }
    }
}

impl Ipv6Header {
    /// Length of an [`Ipv6Header`], in bytes.
    pub const LEN: usize = 40;

    /// Parse an [`Ipv6Header`] from the leading 40 bytes of `bytes`.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        Ok(Self {
            version_traffic_flow: Ipv6VersionTrafficFlow::from_bits(
                read_u32_be(bytes, 0).ok_or(DecodeError::InvalidSourceSize)?,
            ),
            payload_length: read_u16_be(bytes, 4).ok_or(DecodeError::InvalidSourceSize)?,
            next_header: IpNextProtocol::from_u8(
                read_u8(bytes, 6).ok_or(DecodeError::InvalidSourceSize)?,
            ),
            hop_limit: read_u8(bytes, 7).ok_or(DecodeError::InvalidSourceSize)?,
            source_address: read_u128_be(bytes, 8).ok_or(DecodeError::InvalidSourceSize)?,
            destination_address: read_u128_be(bytes, 24).ok_or(DecodeError::InvalidSourceSize)?,
        })
    }

    /// Serialize to 40 big-endian wire bytes.
    pub fn to_bytes(self) -> [u8; Self::LEN] {
        let mut out = [0u8; Self::LEN];
        let _ = write_slice(&mut out, 0, &self.version_traffic_flow.into_bits().to_be_bytes());
        let _ = write_slice(&mut out, 4, &self.payload_length.to_be_bytes());
        let _ = write_slice(&mut out, 6, &[self.next_header.as_u8(), self.hop_limit]);
        let _ = write_slice(&mut out, 8, &self.source_address.to_be_bytes());
        let _ = write_slice(&mut out, 24, &self.destination_address.to_be_bytes());
        out
    }

    /// Write this header into the leading 40 bytes of `dst`.
    pub fn write_to(&self, dst: &mut [u8]) -> Result<(), DecodeError> {
        write_slice(dst, 0, &self.to_bytes()).ok_or(DecodeError::InvalidSourceSize)
    }

    pub const fn version(&self) -> u8 {
        self.version_traffic_flow.version()
    }

    pub const fn traffic_class(&self) -> u8 {
        self.version_traffic_flow.traffic_class()
    }

    pub const fn flow_label(&self) -> u32 {
        self.version_traffic_flow.flow_label()
    }

    pub const fn set_version(&mut self, version: u8) {
        self.version_traffic_flow.set_version(version);
    }

    pub const fn set_traffic_class(&mut self, tc: u8) {
        self.version_traffic_flow.set_traffic_class(tc);
    }

    pub const fn set_flow_label(&mut self, flow: u32) {
        self.version_traffic_flow.set_flow_label(flow);
    }

    pub const fn next_protocol(&self) -> IpNextProtocol {
        self.next_header
    }

    pub const fn source(&self) -> Ipv6Addr {
        Ipv6Addr::from_bits(self.source_address)
    }

    pub const fn destination(&self) -> Ipv6Addr {
        Ipv6Addr::from_bits(self.destination_address)
    }

    /// Get [`Ipv6Header::payload_length`] plus [`Ipv6Header::LEN`].
    pub const fn total_length(&self) -> usize {
        self.payload_length as usize + Ipv6Header::LEN
    }
}

impl Debug for Ipv6Header {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Ipv6Header")
            .field("version", &self.version())
            .field("traffic_class", &self.traffic_class())
            .field("flow_label", &self.flow_label())
            .field("payload_length", &self.payload_length)
            .field("next_header", &self.next_header)
            .field("hop_limit", &self.hop_limit)
            .field("source_address", &self.source())
            .field("destination_address", &self.destination())
            .finish()
    }
}

/// An [`Ipv6`] [`Decoder`].
pub struct Ipv6Decoder {
    /// Fail if version field is not `6`.
    pub version: bool,
    /// Fail if IPv6 header length is too big.
    pub length: bool,
    /// Truncate the buffer if it's longer than header length.
    pub truncate: bool,
}

impl Ipv6Decoder {
    /// Validate as *much* as possible about the decoded packet.
    pub const CHECK_ALL: Self = Self { version: true, length: true, truncate: true };

    /// Validate as *little* as possible about the decoded packet.
    pub const UNCHECKED: Self = Self { version: false, length: false, truncate: false };
}

impl Decoder<[u8], Ipv6<[u8]>> for Ipv6Decoder {
    fn validate(&self, bytes: &[u8]) -> Result<usize, DecodeError> {
        let ipv6 = Ipv6::<[u8]>::try_ref_from_bytes(bytes)?;
        let hdr = ipv6.header();

        if self.version && hdr.version() != 6 {
            return Err(DecodeError::InvalidValue("version"));
        }

        let total_len = hdr.total_length();
        if (self.length || self.truncate) && total_len > bytes.len() {
            return Err(DecodeError::InvalidValue("total length"));
        }

        Ok(if self.truncate { total_len } else { bytes.len() })
    }
}

/// A [`Decoder`] for [`Ipv6`] payload into a transport protocol like [`Udp`] or [`Tcp`].
pub struct Ipv6PayloadDecoder<Inner> {
    /// Assert that [`IpNextProtocol`] matches the payload.
    pub ip_next_protocol: bool,
    /// Decoder for the inner transport protocol.
    pub inner: Inner,
}

macro_rules! impl_ipv6_payload_decoder {
    ($proto:ident, $decoder:ty, $proto_str:literal, $from_fn:ident, $checksum_fn:ident) => {
        impl Ipv6PayloadDecoder<$decoder> {
            /// Validate as *much* as possible about the decoded payload.
            pub const CHECK_ALL: Self =
                Self { ip_next_protocol: true, inner: <$decoder>::CHECK_ALL };

            /// Validate as *little* as possible about the decoded payload.
            pub const UNCHECKED: Self =
                Self { ip_next_protocol: false, inner: <$decoder>::UNCHECKED };
        }

        impl Decoder<Ipv6<[u8]>, Ipv6<$proto>> for Ipv6PayloadDecoder<$decoder> {
            fn validate(&self, ipv6: Ipv6Ref<'_, [u8]>) -> Result<usize, DecodeError> {
                let hdr = ipv6.header();
                if self.ip_next_protocol && hdr.next_protocol() != IpNextProtocol::$proto {
                    return Err(DecodeError::InvalidValue("protocol"));
                }

                let payload = ipv6.payload_bytes();
                if self.inner.checksum {
                    let proto = $proto::<[u8]>::try_ref_from_bytes(payload)?;
                    let pseudo = PseudoHeaderV6::$from_fn(
                        hdr.source_address,
                        hdr.destination_address,
                        proto,
                    );
                    let expected_csum = crate::packet::util::$checksum_fn(pseudo, proto);
                    if expected_csum != proto.header().checksum {
                        return Err(DecodeError::InvalidValue(concat!($proto_str, " checksum")));
                    }
                }

                let len = self.inner.validate(payload)?;
                Ok(len + Ipv6Header::LEN)
            }
        }
    };
}

impl_ipv6_payload_decoder!(Tcp, TcpDecoder, "TCP", from_tcp, checksum_tcp_with_skip);
impl_ipv6_payload_decoder!(Udp, UdpDecoder, "UDP", from_udp, checksum_udp_with_skip);

#[cfg(test)]
mod tests {
    use super::{Ipv6, Ipv6Decoder};
    use crate::packet::{Decoder, IpNextProtocol, Ipv6Header, PacketKind};
    use std::{net::Ipv6Addr, str::FromStr};

    const EXAMPLE_IPV6_ICMP: &[u8] = &[
        0x60, 0x8, 0xc7, 0xf3, 0x0, 0x40, 0x3a, 0x40, 0xfc, 0x0, 0xbb, 0xbb, 0xbb, 0xbb, 0xbb, 0x1,
        0x0, 0xd, 0x0, 0x0, 0x0, 0xc, 0xc2, 0xdd, 0x26, 0x6, 0x47, 0x0, 0x47, 0x0, 0x0, 0x0, 0x0,
        0x0, 0x0, 0x0, 0x0, 0x0, 0x11, 0x11, 0x80, 0x0, 0x2d, 0xc5, 0x0, 0x2f, 0x0, 0xb, 0x1c,
        0xa7, 0x87, 0x68, 0x0, 0x0, 0x0, 0x0, 0x35, 0x1b, 0x3, 0x0, 0x0, 0x0, 0x0, 0x0, 0x10, 0x11,
        0x12, 0x13, 0x14, 0x15, 0x16, 0x17, 0x18, 0x19, 0x1a, 0x1b, 0x1c, 0x1d, 0x1e, 0x1f, 0x20,
        0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28, 0x29, 0x2a, 0x2b, 0x2c, 0x2d, 0x2e, 0x2f,
        0x30, 0x31, 0x32, 0x33, 0x34, 0x35, 0x36, 0x37,
    ];

    #[test]
    fn ipv6_decode_and_validate() {
        let ipv6 =
            Decoder::<[u8], Ipv6<[u8]>>::decode_ref(&Ipv6Decoder::CHECK_ALL, EXAMPLE_IPV6_ICMP)
                .expect("IPv6 packet is valid");
        assert_eq!(ipv6.as_bytes(), EXAMPLE_IPV6_ICMP);
    }

    #[test]
    fn ipv6_header_layout() {
        let packet = Ipv6::<[u8]>::try_ref_from_bytes(EXAMPLE_IPV6_ICMP).unwrap();
        let header = packet.header();

        assert_eq!(header.version(), 6);
        assert_eq!(header.traffic_class(), 0);
        assert_eq!(header.flow_label(), 0x8c7f3);
        assert_eq!(header.payload_length, 64);
        assert_eq!(usize::from(header.payload_length), packet.payload_bytes().len());
        assert_eq!(header.next_protocol(), IpNextProtocol::Icmpv6);
        assert_eq!(header.hop_limit, 64);
        assert_eq!(header.source(), Ipv6Addr::from_str("fc00:bbbb:bbbb:bb01:d:0:c:c2dd").unwrap());
        assert_eq!(header.destination(), Ipv6Addr::from_str("2606:4700:4700::1111").unwrap());
        assert_eq!(Ipv6Header::LEN + packet.payload_bytes().len(), EXAMPLE_IPV6_ICMP.len());

        Decoder::<[u8], Ipv6<[u8]>>::decode_ref(&Ipv6Decoder::CHECK_ALL, EXAMPLE_IPV6_ICMP)
            .expect("Packet is valid");
    }
}
