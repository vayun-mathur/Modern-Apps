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
use std::marker::PhantomData;

use crate::packet::util::{read_u16_be, write_slice};
use crate::packet::{ByteView, ByteViewMut, DecodeError, Decoder, PacketKind};

/// Marker type for a UDP packet (`header` + `payload`).
pub struct Udp<Payload: ?Sized = [u8]>(PhantomData<Payload>);

/// Immutable borrowed view over a UDP datagram.
pub struct UdpRef<'a, Payload: ?Sized = [u8]> {
    bytes: &'a [u8],
    _payload: PhantomData<Payload>,
}

impl<Payload: ?Sized> Clone for UdpRef<'_, Payload> {
    fn clone(&self) -> Self {
        *self
    }
}

impl<Payload: ?Sized> Copy for UdpRef<'_, Payload> {}

/// Mutable borrowed view over a UDP datagram.
pub struct UdpMut<'a, Payload: ?Sized = [u8]> {
    bytes: &'a mut [u8],
    _payload: PhantomData<Payload>,
}

impl<'a, Payload: ?Sized> ByteView<'a> for UdpRef<'a, Payload> {
    #[inline]
    fn as_bytes_ref(self) -> &'a [u8] {
        self.bytes
    }
}

impl<'a, Payload: ?Sized> ByteViewMut<'a> for UdpMut<'a, Payload> {
    #[inline]
    fn as_bytes(&self) -> &[u8] {
        self.bytes
    }

    #[inline]
    fn into_bytes_mut(self) -> &'a mut [u8] {
        self.bytes
    }
}

impl<Payload: PacketKind + ?Sized> PacketKind for Udp<Payload> {
    type Ref<'a> = UdpRef<'a, Payload>;
    type Mut<'a> = UdpMut<'a, Payload>;
    const MIN_LEN: usize = UdpHeader::LEN + Payload::MIN_LEN;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<UdpRef<'_, Payload>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(UdpRef { bytes, _payload: PhantomData })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<UdpMut<'_, Payload>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(UdpMut { bytes, _payload: PhantomData })
    }
}

impl<'a, Payload: ?Sized> UdpRef<'a, Payload> {
    pub(crate) fn from_unchecked_empty() -> Self {
        Self { bytes: &[], _payload: PhantomData }
    }

    /// Return the full wire bytes (header + payload).
    pub fn as_bytes(&self) -> &'a [u8] {
        self.bytes
    }

    /// Decode the 8-byte UDP header.
    pub fn header(&self) -> UdpHeader {
        UdpHeader::from_bytes(self.bytes).unwrap_or(UdpHeader::new(0, 0, 0, 0))
    }

    /// Return the UDP payload bytes after the 8-byte header.
    pub fn payload(&self) -> &'a [u8] {
        self.bytes.get(UdpHeader::LEN..).unwrap_or(&[])
    }
}

impl<Payload: ?Sized> UdpMut<'_, Payload> {
    pub(crate) fn from_unchecked_empty() -> Self {
        Self { bytes: &mut [], _payload: PhantomData }
    }

    /// Decode the 8-byte UDP header.
    pub fn header(&self) -> UdpHeader {
        UdpHeader::from_bytes(self.bytes).unwrap_or(UdpHeader::new(0, 0, 0, 0))
    }

    /// Overwrite the 8-byte UDP header in place.
    pub fn set_header(&mut self, header: &UdpHeader) {
        let _ = header.write_to(self.bytes);
    }

    /// Update the UDP source port in place.
    pub fn set_source_port(&mut self, port: u16) {
        let _ = write_slice(self.bytes, 0, &port.to_be_bytes());
    }

    /// Update the UDP destination port in place.
    pub fn set_destination_port(&mut self, port: u16) {
        let _ = write_slice(self.bytes, 2, &port.to_be_bytes());
    }

    /// Update the UDP length field in place.
    pub fn set_length(&mut self, length: u16) {
        let _ = write_slice(self.bytes, 4, &length.to_be_bytes());
    }

    /// Update the UDP checksum field in place.
    pub fn set_checksum(&mut self, checksum: u16) {
        let _ = write_slice(self.bytes, UdpHeader::CHECKSUM_OFFSET, &checksum.to_be_bytes());
    }

    /// Return the UDP payload bytes immutably.
    pub fn payload(&self) -> &[u8] {
        self.bytes.get(UdpHeader::LEN..).unwrap_or(&[])
    }

    /// Return the UDP payload bytes mutably.
    pub fn payload_mut(&mut self) -> &mut [u8] {
        self.bytes.get_mut(UdpHeader::LEN..).unwrap_or(&mut [])
    }
}

impl<Payload: ?Sized> fmt::Debug for UdpRef<'_, Payload> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Udp")
            .field("header", &self.header())
            .field("payload", &self.payload())
            .finish()
    }
}

/// A UDP header.
#[derive(Clone, Copy, PartialEq, Eq)]
pub struct UdpHeader {
    /// UDP source port.
    pub source_port: u16,
    /// UDP destination port.
    pub destination_port: u16,
    /// Length of the UDP packet (including header) in bytes.
    pub length: u16,
    /// Checksum of the UDP packet.
    pub checksum: u16,
}

impl UdpHeader {
    /// Length of a [`UdpHeader`], in bytes.
    pub const LEN: usize = 8;
    /// Byte offset of the `checksum` field within a UDP header.
    pub const CHECKSUM_OFFSET: usize = 6;

    /// Create a new [`UdpHeader`] with the provided fields.
    pub const fn new(source_port: u16, destination_port: u16, length: u16, checksum: u16) -> Self {
        UdpHeader { source_port, destination_port, length, checksum }
    }

    /// Parse a [`UdpHeader`] from the leading 8 bytes of `bytes`.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        let source_port = read_u16_be(bytes, 0).ok_or(DecodeError::InvalidSourceSize)?;
        let destination_port = read_u16_be(bytes, 2).ok_or(DecodeError::InvalidSourceSize)?;
        let length = read_u16_be(bytes, 4).ok_or(DecodeError::InvalidSourceSize)?;
        let checksum = read_u16_be(bytes, 6).ok_or(DecodeError::InvalidSourceSize)?;
        Ok(Self { source_port, destination_port, length, checksum })
    }

    /// Serialize to 8 big-endian wire bytes.
    pub const fn to_bytes(self) -> [u8; Self::LEN] {
        let [sp0, sp1] = self.source_port.to_be_bytes();
        let [dp0, dp1] = self.destination_port.to_be_bytes();
        let [l0, l1] = self.length.to_be_bytes();
        let [c0, c1] = self.checksum.to_be_bytes();
        [sp0, sp1, dp0, dp1, l0, l1, c0, c1]
    }

    /// Write this header into the leading 8 bytes of `dst`.
    pub fn write_to(&self, dst: &mut [u8]) -> Result<(), DecodeError> {
        write_slice(dst, 0, &self.to_bytes()).ok_or(DecodeError::InvalidSourceSize)
    }
}

impl fmt::Debug for UdpHeader {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("UdpHeader")
            .field("source_port", &self.source_port)
            .field("destination_port", &self.destination_port)
            .field("length", &self.length)
            .field("checksum", &self.checksum)
            .finish()
    }
}

/// A [`Decoder`] for [`Udp`] datagrams.
pub struct UdpDecoder {
    /// Validate UDP length field.
    pub length: bool,
    /// Validate UDP checksum field. Only applies if decoding into an IP packet.
    pub checksum: bool,
}

impl UdpDecoder {
    /// Validate as *much* as possible about the UDP packet.
    pub const CHECK_ALL: Self = Self { length: true, checksum: true };

    /// Validate as *little* as possible about the UDP packet.
    pub const UNCHECKED: Self = Self { length: false, checksum: false };
}

/// Decode a byte slice into a [`Udp`] packet (without an IP header).
impl Decoder<[u8], Udp> for UdpDecoder {
    fn validate(&self, bytes: &[u8]) -> Result<usize, DecodeError> {
        let udp = Udp::<[u8]>::try_ref_from_bytes(bytes)?;

        if self.length {
            let udp_len = usize::from(udp.header().length);
            if bytes.len() != udp_len {
                return Err(DecodeError::InvalidValue("UDP Length"));
            }
        }

        Ok(bytes.len())
    }
}
