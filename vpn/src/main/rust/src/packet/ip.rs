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
use std::net::IpAddr;

use crate::packet::{
    ByteView, ByteViewMut, DecodeError, Decoder, Either, Ipv4, Ipv4Decoder, Ipv4Header,
    Ipv4Options, Ipv4Ref, Ipv6, Ipv6Decoder, Ipv6Header, Ipv6Ref, PacketKind,
};

/// A pure-Rust bitfield wrapper containing the `version` nibble shared between IPv4 and IPv6.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub struct IpvxVersion(pub u8);

impl IpvxVersion {
    /// Create a zeroed version byte.
    pub const fn new() -> Self {
        Self(0)
    }

    /// Wrap raw wire bits.
    pub const fn from_bits(bits: u8) -> Self {
        Self(bits)
    }

    /// Extract raw wire bits.
    pub const fn into_bits(self) -> u8 {
        self.0
    }

    /// Return the 4-bit IP version (high nibble).
    pub const fn version(self) -> u8 {
        self.0 >> 4
    }

    /// Return a copy with the 4-bit IP version set.
    pub const fn with_version(self, version: u8) -> Self {
        Self((self.0 & 0x0F) | ((version & 0x0F) << 4))
    }
}

/// Marker type for an IP packet (IPv4 or IPv6), including headers.
pub struct Ip;

/// Immutable borrowed view of an IP packet (at least 1 byte long).
#[derive(Clone, Copy, PartialEq, Eq)]
pub struct IpRef<'a> {
    bytes: &'a [u8],
}

/// Mutable borrowed view of an IP packet (at least 1 byte long).
pub struct IpMut<'a> {
    bytes: &'a mut [u8],
}

impl<'a> ByteView<'a> for IpRef<'a> {
    #[inline]
    fn as_bytes_ref(self) -> &'a [u8] {
        self.bytes
    }
}

impl<'a> ByteViewMut<'a> for IpMut<'a> {
    #[inline]
    fn as_bytes(&self) -> &[u8] {
        self.bytes
    }

    #[inline]
    fn into_bytes_mut(self) -> &'a mut [u8] {
        self.bytes
    }
}

impl PacketKind for Ip {
    type Ref<'a> = IpRef<'a>;
    type Mut<'a> = IpMut<'a>;
    const MIN_LEN: usize = 1;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<IpRef<'_>, DecodeError> {
        if bytes.is_empty() {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(IpRef { bytes })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<IpMut<'_>, DecodeError> {
        if bytes.is_empty() {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(IpMut { bytes })
    }
}

type IpVersionView<'a> = Either<Ipv4Ref<'a, [u8]>, Ipv6Ref<'a, [u8]>>;

impl<'a> IpRef<'a> {
    /// Return the underlying wire bytes.
    pub fn as_bytes(&self) -> &'a [u8] {
        self.bytes
    }

    /// Return the shared first byte containing the IP version nibble.
    pub fn header(&self) -> IpvxVersion {
        IpvxVersion::from_bits(self.bytes.first().copied().unwrap_or(0))
    }

    /// Return the 4-bit IP version.
    pub fn version(&self) -> u8 {
        self.header().version()
    }

    fn as_v4_or_v6(&self) -> Option<IpVersionView<'a>> {
        match self.version() {
            4 => Ipv4::<[u8]>::try_ref_from_bytes(self.bytes).ok().map(Either::Left),
            6 => Ipv6::<[u8]>::try_ref_from_bytes(self.bytes).ok().map(Either::Right),
            _ => None,
        }
    }

    /// Try to extract the source [`IpAddr`].
    pub fn source(&self) -> Option<IpAddr> {
        Some(match self.as_v4_or_v6()? {
            Either::Left(ipv4) => ipv4.header().source().into(),
            Either::Right(ipv6) => ipv6.header().source().into(),
        })
    }

    /// Try to extract the destination [`IpAddr`].
    pub fn destination(&self) -> Option<IpAddr> {
        Some(match self.as_v4_or_v6()? {
            Either::Left(ipv4) => ipv4.header().destination().into(),
            Either::Right(ipv6) => ipv6.header().destination().into(),
        })
    }
}

impl fmt::Debug for IpRef<'_> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_struct("Ip")
            .field("version", &self.version())
            .field("len", &self.bytes.len())
            .finish()
    }
}

/// [`Decoder`] for any IP packet ([`Ipv4`] or [`Ipv6`]).
pub struct IpDecoder {
    /// Validate that the IP version is 4 or 6.
    pub version: bool,

    /// Validate that byte length is at least the smallest possible for the IP version
    /// (or IPv4 if `version` is `false`).
    pub min_length: bool,
}

/// Decode a byte slice into an [`Ip`] packet.
impl Decoder<[u8], Ip> for IpDecoder {
    fn validate(&self, bytes: &[u8]) -> Result<usize, DecodeError> {
        let ip = Ip::try_ref_from_bytes(bytes)?;

        let min_length = if self.version {
            match ip.version() {
                4 => Ipv4Header::LEN,
                6 => Ipv6Header::LEN,
                _ => return Err(DecodeError::InvalidValue("version")),
            }
        } else {
            Ipv4Header::LEN
        };

        if self.min_length && bytes.len() < min_length {
            return Err(DecodeError::InvalidValue("length"));
        }

        Ok(bytes.len())
    }
}

/// Decode an [`Ip`] packet into an [`Ipv4`] packet (with optional header fields).
impl Decoder<Ip, Ipv4<Ipv4Options>> for Ipv4Decoder {
    fn validate(&self, ip: IpRef<'_>) -> Result<usize, DecodeError> {
        Decoder::<[u8], Ipv4<Ipv4Options>>::validate(self, ip.as_bytes())
    }
}

/// Decode an [`Ip`] packet into an [`Ipv4`] packet (without optional header fields).
impl Decoder<Ip, Ipv4<[u8]>> for Ipv4Decoder {
    fn validate(&self, ip: IpRef<'_>) -> Result<usize, DecodeError> {
        Decoder::<[u8], Ipv4<[u8]>>::validate(self, ip.as_bytes())
    }
}

/// Decode an [`Ip`] packet into an [`Ipv6`].
impl Decoder<Ip, Ipv6> for Ipv6Decoder {
    fn validate(&self, ip: IpRef<'_>) -> Result<usize, DecodeError> {
        Decoder::<[u8], Ipv6>::validate(self, ip.as_bytes())
    }
}

impl IpDecoder {
    /// Validate as *much* as possible about the IP header.
    pub const CHECK_ALL: Self = Self { version: true, min_length: true };

    /// Validate as *little* as possible about the IP header.
    pub const UNCHECKED: Self = Self { version: false, min_length: false };
}
