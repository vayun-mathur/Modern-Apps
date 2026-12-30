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

use crate::packet::util::write_slice;
use crate::packet::{
    ByteView, ByteViewMut, DecodeError, Decoder, IpNextProtocol, Ipv4, Ipv4Mut, Ipv4Ref, Ipv6,
    Ipv6Mut, Ipv6Ref, Packet, PacketKind, PseudoHeaderV4, PseudoHeaderV6, TcpHeader,
};

/// Marker type for a TCP segment (`header` + `options_and_payload`).
pub struct Tcp<OptionsAndPayload: ?Sized = [u8]>(PhantomData<OptionsAndPayload>);

/// Immutable borrowed view over a TCP segment.
pub struct TcpRef<'a, OptionsAndPayload: ?Sized = [u8]> {
    bytes: &'a [u8],
    _payload: PhantomData<OptionsAndPayload>,
}

impl<P: ?Sized> Clone for TcpRef<'_, P> {
    fn clone(&self) -> Self {
        *self
    }
}

impl<P: ?Sized> Copy for TcpRef<'_, P> {}

/// Mutable borrowed view over a TCP segment.
pub struct TcpMut<'a, OptionsAndPayload: ?Sized = [u8]> {
    bytes: &'a mut [u8],
    _payload: PhantomData<OptionsAndPayload>,
}

impl<'a, P: ?Sized> ByteView<'a> for TcpRef<'a, P> {
    #[inline]
    fn as_bytes_ref(self) -> &'a [u8] {
        self.bytes
    }
}

impl<'a, P: ?Sized> ByteViewMut<'a> for TcpMut<'a, P> {
    #[inline]
    fn as_bytes(&self) -> &[u8] {
        self.bytes
    }

    #[inline]
    fn into_bytes_mut(self) -> &'a mut [u8] {
        self.bytes
    }
}

impl<P: PacketKind + ?Sized> PacketKind for Tcp<P> {
    type Ref<'a> = TcpRef<'a, P>;
    type Mut<'a> = TcpMut<'a, P>;
    const MIN_LEN: usize = TcpHeader::LEN + P::MIN_LEN;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<TcpRef<'_, P>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(TcpRef { bytes, _payload: PhantomData })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<TcpMut<'_, P>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(TcpMut { bytes, _payload: PhantomData })
    }
}

impl fmt::Debug for TcpRef<'_> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Tcp")
            .field("header", &self.header())
            .field("options", &self.options())
            .field("payload", &self.payload())
            .finish()
    }
}

/// A [`Decoder`] for [`Tcp`] packets.
pub struct TcpDecoder {
    /// Validate TCP `data_offset` field.
    pub data_offset: bool,
    /// Validate TCP checksum field. Only applies if decoding into an IP packet.
    pub checksum: bool,
}

impl<'a, P: ?Sized> TcpRef<'a, P> {
    pub(crate) fn from_unchecked_empty() -> Self {
        Self { bytes: &[], _payload: PhantomData }
    }

    /// Return the full wire bytes of this TCP segment.
    pub fn as_bytes(&self) -> &'a [u8] {
        self.bytes
    }

    /// Decode the 20-byte TCP header.
    pub fn header(&self) -> TcpHeader {
        TcpHeader::from_bytes(self.bytes).unwrap_or_default()
    }

    /// Return the raw options + payload slice after the 20-byte header.
    pub fn options_and_payload(&self) -> &'a [u8] {
        self.bytes.get(TcpHeader::LEN..).unwrap_or(&[])
    }

    /// Get the length of the TCP header options, in bytes.
    pub fn options_len(&self) -> Option<usize> {
        let data_offset = usize::from(self.header().data_offset());
        let options_words = data_offset.checked_sub(5)?;
        Some(options_words * size_of::<u32>())
    }

    /// Get the TCP payload portion of this segment.
    pub fn payload(&self) -> Option<&'a [u8]> {
        let i = self.options_len()?;
        self.options_and_payload().get(i..)
    }

    /// Get the TCP options portion of the header.
    pub fn options(&self) -> Option<&'a [u8]> {
        let i = self.options_len()?;
        self.options_and_payload().get(..i)
    }
}

impl<P: ?Sized> TcpMut<'_, P> {
    pub(crate) fn from_unchecked_empty() -> Self {
        Self { bytes: &mut [], _payload: PhantomData }
    }

    /// Decode the 20-byte TCP header.
    pub fn header(&self) -> TcpHeader {
        TcpHeader::from_bytes(self.bytes).unwrap_or_default()
    }

    /// Overwrite the 20-byte TCP header in place.
    pub fn set_header(&mut self, header: &TcpHeader) {
        let _ = header.write_to(self.bytes);
    }

    /// Update the TCP checksum field in place.
    pub fn set_checksum(&mut self, checksum: u16) {
        let _ = write_slice(self.bytes, TcpHeader::CHECKSUM_OFFSET, &checksum.to_be_bytes());
    }
}

impl Ipv4Ref<'_, Tcp> {
    /// Calculate and return the TCP checksum for this packet.
    #[must_use]
    pub fn calculate_tcp_checksum(&self) -> u16 {
        let tcp = self.payload();
        let hdr = self.header();
        let pseudo = PseudoHeaderV4::from_bytes(
            hdr.source_address,
            hdr.destination_address,
            IpNextProtocol::Tcp,
            tcp.as_bytes(),
        );
        crate::packet::util::checksum_tcp_with_skip(pseudo, tcp)
    }
}

impl Ipv4Mut<'_, Tcp> {
    /// Calculate and return the TCP checksum for this packet.
    #[must_use]
    pub fn calculate_tcp_checksum(&self) -> u16 {
        self.as_ref_view().calculate_tcp_checksum()
    }

    /// Calculate and set the TCP checksum for this packet.
    pub fn update_tcp_checksum(&mut self) {
        let csum = self.calculate_tcp_checksum();
        self.payload_mut().set_checksum(csum);
    }
}

impl Packet<Ipv4<Tcp>> {
    /// Calculate and return the TCP checksum for this packet.
    #[must_use]
    pub fn calculate_tcp_checksum(&self) -> u16 {
        self.as_view().map(|v| v.calculate_tcp_checksum()).unwrap_or(0)
    }

    /// Calculate and set the TCP checksum for this packet.
    pub fn update_tcp_checksum(&mut self) {
        if let Some(mut v) = self.as_view_mut() {
            v.update_tcp_checksum();
        }
    }
}

impl Ipv6Ref<'_, Tcp> {
    /// Calculate and return the TCP checksum for this packet.
    #[must_use]
    pub fn calculate_tcp_checksum(&self) -> u16 {
        let tcp = self.payload();
        let hdr = self.header();
        let pseudo = PseudoHeaderV6::from_bytes(
            hdr.source_address,
            hdr.destination_address,
            IpNextProtocol::Tcp,
            tcp.as_bytes(),
        );
        crate::packet::util::checksum_tcp_with_skip(pseudo, tcp)
    }
}

impl Ipv6Mut<'_, Tcp> {
    /// Calculate and return the TCP checksum for this packet.
    #[must_use]
    pub fn calculate_tcp_checksum(&self) -> u16 {
        self.as_ref_view().calculate_tcp_checksum()
    }

    /// Calculate and set the TCP checksum for this packet.
    pub fn update_tcp_checksum(&mut self) {
        let csum = self.calculate_tcp_checksum();
        self.payload_mut().set_checksum(csum);
    }
}

impl Packet<Ipv6<Tcp>> {
    /// Calculate and return the TCP checksum for this packet.
    #[must_use]
    pub fn calculate_tcp_checksum(&self) -> u16 {
        self.as_view().map(|v| v.calculate_tcp_checksum()).unwrap_or(0)
    }

    /// Calculate and set the TCP checksum for this packet.
    pub fn update_tcp_checksum(&mut self) {
        if let Some(mut v) = self.as_view_mut() {
            v.update_tcp_checksum();
        }
    }
}

/// Decode a byte slice into [`Tcp`].
impl Decoder<[u8], Tcp> for TcpDecoder {
    fn validate(&self, bytes: &[u8]) -> Result<usize, DecodeError> {
        let tcp = Tcp::<[u8]>::try_ref_from_bytes(bytes)?;

        if self.data_offset && tcp.payload().is_none() {
            return Err(DecodeError::InvalidValue("TCP data_offset"));
        }

        Ok(bytes.len())
    }
}

impl TcpDecoder {
    /// Validate as *much* as possible about the TCP packet.
    pub const CHECK_ALL: Self = Self { data_offset: true, checksum: true };

    /// Validate as *little* as possible about the TCP packet.
    pub const UNCHECKED: Self = Self { data_offset: false, checksum: false };
}

#[cfg(test)]
include!("tcp_tests.rs");
