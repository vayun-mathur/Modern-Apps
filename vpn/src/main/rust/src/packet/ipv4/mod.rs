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

mod header;
mod protocol;
pub use header::*;
pub use protocol::*;

use crate::packet::util::write_slice;
use crate::packet::{
    ByteView, ByteViewMut, DecodeError, Decoder, PacketError, PacketKind, PseudoHeaderV4, Tcp,
    TcpDecoder, TcpMut, TcpRef, Udp, UdpDecoder, UdpMut, UdpRef,
};

/// Marker type for an IPv4 packet (`header` + `payload`).
pub struct Ipv4<Payload: ?Sized = [u8]>(PhantomData<Payload>);

impl Ipv4 {
    /// Maximum possible length of an IPv4 packet.
    pub const MAX_LEN: usize = 65535;
}

/// Immutable borrowed view over an IPv4 packet.
pub struct Ipv4Ref<'a, Payload: ?Sized = [u8]> {
    bytes: &'a [u8],
    _payload: PhantomData<Payload>,
}

impl<P: ?Sized> Clone for Ipv4Ref<'_, P> {
    fn clone(&self) -> Self {
        *self
    }
}

impl<P: ?Sized> Copy for Ipv4Ref<'_, P> {}

/// Mutable borrowed view over an IPv4 packet.
pub struct Ipv4Mut<'a, Payload: ?Sized = [u8]> {
    bytes: &'a mut [u8],
    _payload: PhantomData<Payload>,
}

impl<'a, P: ?Sized> ByteView<'a> for Ipv4Ref<'a, P> {
    #[inline]
    fn as_bytes_ref(self) -> &'a [u8] {
        self.bytes
    }
}

impl<'a, P: ?Sized> ByteViewMut<'a> for Ipv4Mut<'a, P> {
    #[inline]
    fn as_bytes(&self) -> &[u8] {
        self.bytes
    }

    #[inline]
    fn into_bytes_mut(self) -> &'a mut [u8] {
        self.bytes
    }
}

impl<P: PacketKind + ?Sized> PacketKind for Ipv4<P> {
    type Ref<'a> = Ipv4Ref<'a, P>;
    type Mut<'a> = Ipv4Mut<'a, P>;
    const MIN_LEN: usize = Ipv4Header::LEN + P::MIN_LEN;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<Ipv4Ref<'_, P>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(Ipv4Ref { bytes, _payload: PhantomData })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<Ipv4Mut<'_, P>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(Ipv4Mut { bytes, _payload: PhantomData })
    }
}

impl<'a, P: ?Sized> Ipv4Ref<'a, P> {
    /// Return the full wire bytes of this IPv4 packet.
    pub fn as_bytes(&self) -> &'a [u8] {
        self.bytes
    }

    /// Decode the 20-byte IPv4 header.
    pub fn header(&self) -> Ipv4Header {
        Ipv4Header::from_bytes(self.bytes).unwrap_or_default()
    }

    /// Return the bytes immediately following the fixed 20-byte IPv4 header.
    pub fn payload_bytes(&self) -> &'a [u8] {
        self.bytes.get(Ipv4Header::LEN..).unwrap_or(&[])
    }
}

impl<'a> Ipv4Ref<'a, Udp> {
    /// View the UDP payload.
    pub fn payload(&self) -> UdpRef<'a> {
        Udp::<[u8]>::try_ref_from_bytes(self.payload_bytes())
            .unwrap_or_else(|_| UdpRef::from_unchecked_empty())
    }
}

impl<'a> Ipv4Ref<'a, Tcp> {
    /// View the TCP payload.
    pub fn payload(&self) -> TcpRef<'a> {
        Tcp::<[u8]>::try_ref_from_bytes(self.payload_bytes())
            .unwrap_or_else(|_| TcpRef::from_unchecked_empty())
    }
}

impl<P: ?Sized> Ipv4Mut<'_, P> {
    /// Borrow an immutable view of this IPv4 packet.
    pub fn as_ref_view(&self) -> Ipv4Ref<'_, P> {
        Ipv4Ref { bytes: self.bytes, _payload: PhantomData }
    }

    /// Decode the 20-byte IPv4 header.
    pub fn header(&self) -> Ipv4Header {
        Ipv4Header::from_bytes(self.bytes).unwrap_or_default()
    }

    /// Overwrite the 20-byte IPv4 header in place.
    pub fn set_header(&mut self, header: &Ipv4Header) {
        let _ = header.write_to(self.bytes);
    }

    /// Update [`Ipv4Header::total_len`] according to the total byte length of this packet.
    pub fn try_update_ip_len(&mut self) -> Result<(), PacketError> {
        let total_len: u16 = self.bytes.len().try_into().map_err(|_| PacketError::Ipv4TooLarge)?;
        let _ = write_slice(self.bytes, 2, &total_len.to_be_bytes());
        Ok(())
    }
}

impl Ipv4Mut<'_, Udp> {
    /// Mutably view the UDP payload.
    pub fn payload_mut(&mut self) -> UdpMut<'_> {
        let payload = self.bytes.get_mut(Ipv4Header::LEN..).unwrap_or(&mut []);
        Udp::<[u8]>::try_mut_from_bytes(payload).unwrap_or_else(|_| UdpMut::from_unchecked_empty())
    }
}

impl Ipv4Mut<'_, Tcp> {
    /// Mutably view the TCP payload.
    pub fn payload_mut(&mut self) -> TcpMut<'_> {
        let payload = self.bytes.get_mut(Ipv4Header::LEN..).unwrap_or(&mut []);
        Tcp::<[u8]>::try_mut_from_bytes(payload).unwrap_or_else(|_| TcpMut::from_unchecked_empty())
    }
}

impl<P: ?Sized> fmt::Debug for Ipv4Ref<'_, P> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Ipv4")
            .field("header", &self.header())
            .field("payload_len", &self.payload_bytes().len())
            .finish()
    }
}

/// Marker type for IPv4 header options followed by payload `T`.
pub struct Ipv4Options<T: ?Sized = [u8]>(PhantomData<T>);

/// Immutable borrowed view over IPv4 options and payload.
pub struct Ipv4OptionsRef<'a, T: ?Sized = [u8]> {
    bytes: &'a [u8],
    _payload: PhantomData<T>,
}

impl<T: ?Sized> Clone for Ipv4OptionsRef<'_, T> {
    fn clone(&self) -> Self {
        *self
    }
}

impl<T: ?Sized> Copy for Ipv4OptionsRef<'_, T> {}

/// Mutable borrowed view over IPv4 options and payload.
pub struct Ipv4OptionsMut<'a, T: ?Sized = [u8]> {
    bytes: &'a mut [u8],
    _payload: PhantomData<T>,
}

impl<'a, T: ?Sized> ByteView<'a> for Ipv4OptionsRef<'a, T> {
    #[inline]
    fn as_bytes_ref(self) -> &'a [u8] {
        self.bytes
    }
}

impl<'a, T: ?Sized> ByteViewMut<'a> for Ipv4OptionsMut<'a, T> {
    #[inline]
    fn as_bytes(&self) -> &[u8] {
        self.bytes
    }

    #[inline]
    fn into_bytes_mut(self) -> &'a mut [u8] {
        self.bytes
    }
}

impl<T: PacketKind + ?Sized> PacketKind for Ipv4Options<T> {
    type Ref<'a> = Ipv4OptionsRef<'a, T>;
    type Mut<'a> = Ipv4OptionsMut<'a, T>;
    const MIN_LEN: usize = T::MIN_LEN;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<Ipv4OptionsRef<'_, T>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(Ipv4OptionsRef { bytes, _payload: PhantomData })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<Ipv4OptionsMut<'_, T>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(Ipv4OptionsMut { bytes, _payload: PhantomData })
    }
}

impl<'a, P: PacketKind + ?Sized> Ipv4Ref<'a, Ipv4Options<P>> {
    fn options_and_payload_bytes(&self) -> Result<(&'a [u8], &'a [u8]), PacketError> {
        let header_len = usize::from(self.header().ihl()) * size_of::<u32>();
        let Some(options_len) = header_len.checked_sub(Ipv4Header::LEN) else {
            return Err(PacketError::InvalidIhl);
        };
        self.payload_bytes().split_at_checked(options_len).ok_or(PacketError::IhlLargerThanHeader)
    }

    /// Get the payload of this IPv4 packet after skipping any IPv4 header options.
    pub fn payload(&self) -> Result<P::Ref<'a>, PacketError> {
        let (_, payload_bytes) = self.options_and_payload_bytes()?;
        Ok(P::try_ref_from_bytes(payload_bytes)?)
    }
}

/// A [`Decoder`] from an [`Ipv4`] with [`Ipv4Options`] into an [`Ipv4`] without options.
pub struct Ipv4AssumeNoOptions;

/// An [`Ipv4`] [`Decoder`].
pub struct Ipv4Decoder {
    /// Fail if IP version field is not `4`.
    pub version: bool,
    /// Fail if IHL is invalid (<5 or too big).
    pub ihl: bool,
    /// Fail if IPv4 header checksum is incorrect.
    pub checksum: bool,
    /// Fail if IPv4 header length is invalid or too big.
    pub length: bool,
    /// Truncate the buffer if it's longer than header lengths.
    pub truncate: bool,
}

impl Ipv4Decoder {
    /// Validate as *much* as possible about the decoded packet.
    pub const CHECK_ALL: Self =
        Self { version: true, ihl: true, checksum: true, length: true, truncate: true };

    /// Validate as *little* as possible about the decoded packet.
    pub const UNCHECKED: Self =
        Self { version: false, ihl: false, checksum: false, length: false, truncate: false };
}

impl Decoder<[u8], Ipv4<Ipv4Options<[u8]>>> for Ipv4Decoder {
    fn validate(&self, bytes: &[u8]) -> Result<usize, DecodeError> {
        let ipv4 = Ipv4::<[u8]>::try_ref_from_bytes(bytes)?;
        let len = validate_ipv4(self, ipv4)?;

        if self.ihl {
            let ihl = usize::from(ipv4.header().ihl());
            if ihl < 5 || ihl * size_of::<u32>() > bytes.len() {
                return Err(DecodeError::InvalidValue("IHL"));
            }
        }

        Ok(len)
    }
}

impl Decoder<Ipv4<Ipv4Options<[u8]>>, Ipv4<[u8]>> for Ipv4AssumeNoOptions {
    fn validate(&self, ipv4: Ipv4Ref<'_, Ipv4Options<[u8]>>) -> Result<usize, DecodeError> {
        if ipv4.header().ihl() == 5 {
            Ok(ipv4.as_bytes().len())
        } else {
            Err(DecodeError::InvalidValue("IHL"))
        }
    }
}

impl Decoder<[u8], Ipv4<[u8]>> for Ipv4Decoder {
    fn validate(&self, bytes: &[u8]) -> Result<usize, DecodeError> {
        let ipv4 = Ipv4::<[u8]>::try_ref_from_bytes(bytes)?;
        let len = validate_ipv4(self, ipv4)?;

        if self.ihl && usize::from(ipv4.header().ihl()) != 5 {
            return Err(DecodeError::InvalidValue("IHL"));
        }

        Ok(len)
    }
}

fn validate_ipv4(d: &Ipv4Decoder, ipv4: Ipv4Ref<'_>) -> Result<usize, DecodeError> {
    let buf_len = ipv4.as_bytes().len();
    let hdr = ipv4.header();

    if d.version && hdr.version() != 4 {
        return Err(DecodeError::InvalidValue("version"));
    }

    if d.checksum {
        let expected_csum = hdr.compute_checksum();
        if hdr.header_checksum != expected_csum {
            return Err(DecodeError::InvalidValue("checksum"));
        }
    }

    let total_len = usize::from(hdr.total_len);
    if (d.length || d.truncate) && (total_len > buf_len || total_len < Ipv4Header::LEN) {
        return Err(DecodeError::InvalidValue("total_len"));
    }

    Ok(if d.truncate { total_len } else { buf_len })
}

/// A [`Decoder`] for [`Ipv4`] payload into a transport protocol like [`Udp`] or [`Tcp`].
pub struct Ipv4PayloadDecoder<Inner> {
    /// Assert that [`IpNextProtocol`] matches the payload.
    pub ip_next_protocol: bool,
    /// Assert that the IP packet is not a fragment.
    pub dont_fragment: bool,
    /// Decoder for the inner transport protocol.
    pub inner: Inner,
}

macro_rules! impl_ipv4_payload_decoder_consts {
    ($($inner:ty),+ $(,)?) => {
        $(
            impl Ipv4PayloadDecoder<$inner> {
                /// Validate as *much* as possible about the decoded payload.
                pub const CHECK_ALL: Self = Self {
                    ip_next_protocol: true,
                    dont_fragment: true,
                    inner: <$inner>::CHECK_ALL,
                };

                /// Validate as *little* as possible about the decoded payload.
                pub const UNCHECKED: Self = Self {
                    ip_next_protocol: false,
                    dont_fragment: false,
                    inner: <$inner>::UNCHECKED,
                };
            }
        )+
    };
}

impl_ipv4_payload_decoder_consts!(UdpDecoder, TcpDecoder);

impl Decoder<Ipv4<[u8]>, Ipv4<Udp>> for Ipv4PayloadDecoder<UdpDecoder> {
    fn validate(&self, ipv4: Ipv4Ref<'_, [u8]>) -> Result<usize, DecodeError> {
        let hdr = ipv4.header();
        if self.ip_next_protocol && hdr.next_protocol() != IpNextProtocol::Udp {
            return Err(DecodeError::InvalidValue("protocol"));
        }

        if self.dont_fragment && (hdr.fragment_offset() != 0 || hdr.more_fragments()) {
            return Err(DecodeError::InvalidValue("fragment_offset / more_fragments"));
        }

        let payload = ipv4.payload_bytes();
        if self.inner.checksum {
            let udp = Udp::<[u8]>::try_ref_from_bytes(payload)?;
            if udp.header().checksum != 0 {
                let pseudo =
                    PseudoHeaderV4::from_udp(hdr.source_address, hdr.destination_address, udp);
                let expected_csum = crate::packet::util::checksum_udp_with_skip(pseudo, udp);
                if expected_csum != udp.header().checksum {
                    return Err(DecodeError::InvalidValue("UDP checksum"));
                }
            }
        }

        let len = self.inner.validate(payload)?;
        Ok(len + Ipv4Header::LEN)
    }
}

impl Decoder<Ipv4<[u8]>, Ipv4<Tcp>> for Ipv4PayloadDecoder<TcpDecoder> {
    fn validate(&self, ipv4: Ipv4Ref<'_, [u8]>) -> Result<usize, DecodeError> {
        let hdr = ipv4.header();
        if self.ip_next_protocol && hdr.next_protocol() != IpNextProtocol::Tcp {
            return Err(DecodeError::InvalidValue("protocol"));
        }

        if self.dont_fragment && (hdr.fragment_offset() != 0 || hdr.more_fragments()) {
            return Err(DecodeError::InvalidValue("fragment_offset / more_fragments"));
        }

        let payload = ipv4.payload_bytes();
        if self.inner.checksum {
            let tcp = Tcp::<[u8]>::try_ref_from_bytes(payload)?;
            let pseudo = PseudoHeaderV4::from_tcp(hdr.source_address, hdr.destination_address, tcp);
            let expected_csum = crate::packet::util::checksum_tcp_with_skip(pseudo, tcp);
            if expected_csum != tcp.header().checksum {
                return Err(DecodeError::InvalidValue("TCP checksum"));
            }
        }

        let len = self.inner.validate(payload)?;
        Ok(len + Ipv4Header::LEN)
    }
}

#[cfg(test)]
include!("mod_part1.rs");
