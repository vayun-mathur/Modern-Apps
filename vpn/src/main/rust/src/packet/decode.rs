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

use bytes::BytesMut;

use crate::packet::Packet;

/// Immutable borrowed byte-slice view with lifetime `'a`.
pub trait ByteView<'a>: Copy {
    /// Return the underlying byte slice with the view's lifetime.
    fn as_bytes_ref(self) -> &'a [u8];
}

/// Mutable borrowed byte-slice view with lifetime `'a`.
pub trait ByteViewMut<'a> {
    /// Borrow the underlying byte slice immutably.
    fn as_bytes(&self) -> &[u8];
    /// Consume the view and return the underlying mutable byte slice.
    fn into_bytes_mut(self) -> &'a mut [u8];
}

impl<'a> ByteView<'a> for &'a [u8] {
    #[inline]
    fn as_bytes_ref(self) -> &'a [u8] {
        self
    }
}

impl<'a> ByteViewMut<'a> for &'a mut [u8] {
    #[inline]
    fn as_bytes(&self) -> &[u8] {
        self
    }

    #[inline]
    fn into_bytes_mut(self) -> &'a mut [u8] {
        self
    }
}

/// Safe packet marker trait associating a packet type with its borrowed immutable and mutable
/// byte-slice views.
pub trait PacketKind {
    /// Borrowed immutable view over a validated byte slice.
    type Ref<'a>: ByteView<'a>;
    /// Borrowed mutable view over a validated byte slice.
    type Mut<'a>: ByteViewMut<'a>;

    /// Minimum byte length required to form a view of this packet kind.
    const MIN_LEN: usize;

    /// Construct an immutable view from `bytes` if it meets the packet's size requirement.
    fn try_ref_from_bytes(bytes: &[u8]) -> Result<Self::Ref<'_>, DecodeError>;

    /// Construct a mutable view from `bytes` if it meets the packet's size requirement.
    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<Self::Mut<'_>, DecodeError>;
}

impl PacketKind for [u8] {
    type Ref<'a> = &'a [u8];
    type Mut<'a> = &'a mut [u8];
    const MIN_LEN: usize = 0;

    #[inline]
    fn try_ref_from_bytes(bytes: &[u8]) -> Result<&[u8], DecodeError> {
        Ok(bytes)
    }

    #[inline]
    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<&mut [u8], DecodeError> {
        Ok(bytes)
    }
}

/// Trait for packet values that can be serialized into a [`Packet`] byte buffer.
pub trait ToPacketBytes {
    /// Resulting packet kind after writing this value's bytes.
    type Kind: PacketKind + ?Sized;

    /// Append this value's wire representation into `out`.
    fn write_packet_bytes(&self, out: &mut BytesMut);
}

impl ToPacketBytes for [u8] {
    type Kind = [u8];

    fn write_packet_bytes(&self, out: &mut BytesMut) {
        out.extend_from_slice(self);
    }
}

impl<const N: usize> ToPacketBytes for [u8; N] {
    type Kind = [u8];

    fn write_packet_bytes(&self, out: &mut BytesMut) {
        out.extend_from_slice(self);
    }
}

/// A trait that enables safe byte-slice validation and view conversion from one packet kind to
/// another. See [`crate::packet::Ipv4Decoder`] for an example.
pub trait Decoder<Src, Dst>
where
    Src: PacketKind + ?Sized,
    Dst: PacketKind + ?Sized,
{
    /// Validate that `s` is a valid instance of `Dst`.
    ///
    /// The returned `usize` indicates the byte length of `Dst`, which may be smaller than `Src`.
    fn validate(&self, s: Src::Ref<'_>) -> Result<usize, DecodeError>;

    /// Try to decode an immutable `Src` view as a `Dst` view.
    /// See also: [`Decoder::decode_mut`], [`Decoder::decode_owned`].
    fn decode_ref<'a>(&self, source: Src::Ref<'a>) -> Result<Dst::Ref<'a>, DecodeError> {
        let len = self.validate(source)?;
        let bytes = source.as_bytes_ref().get(..len).ok_or(DecodeError::InvalidSourceSize)?;
        Dst::try_ref_from_bytes(bytes)
    }

    /// Try to decode a mutable `Src` view as a mutable `Dst` view.
    /// See also: [`Self::decode_ref`], [`Self::decode_owned`].
    fn decode_mut<'a>(&self, source: Src::Mut<'a>) -> Result<Dst::Mut<'a>, DecodeError> {
        let len = {
            let view = Src::try_ref_from_bytes(source.as_bytes())?;
            self.validate(view)?
        };
        let bytes = source.into_bytes_mut().get_mut(..len).ok_or(DecodeError::InvalidSourceSize)?;
        Dst::try_mut_from_bytes(bytes)
    }

    /// Try to decode an owned `Packet<Src>` as `Packet<Dst>`.
    /// See also: [`Self::decode_ref`], [`Self::decode_mut`].
    fn decode_owned(&self, source: Packet<Src>) -> Result<Packet<Dst>, DecodeError> {
        let len = {
            let view = Src::try_ref_from_bytes(source.as_bytes())?;
            self.validate(view)?
        };
        let mut source = source.into_bytes();
        source.truncate(len);
        Ok(source.cast())
    }
}

/// An error returned by [`Decoder::decode_ref`] and friends.
#[derive(Debug, PartialEq, Eq, thiserror::Error)]
pub enum DecodeError {
    /// Invalid value.
    #[error("Invalid value for {0}")]
    InvalidValue(&'static str),
    /// Bad alignment.
    #[error("Bad alignment")]
    BadAlignment,
    /// Invalid source size.
    #[error("Invalid source size")]
    InvalidSourceSize,
    /// Invalid source data.
    #[error("Invalid source data")]
    InvalidSourceData,
}

/// High-level packet parsing and update errors.
#[derive(Debug, PartialEq, Eq, thiserror::Error)]
pub enum PacketError {
    /// Underlying decoder error.
    #[error(transparent)]
    Decode(#[from] DecodeError),
    /// Unsupported IP version nibble.
    #[error("Bad IP version: {0}")]
    BadIpVersion(u8),
    /// Buffer is too small to hold even a WireGuard packet type byte.
    #[error("Not a wireguard packet, too small.")]
    WgTooSmall,
    /// Unknown WireGuard packet type or invalid size for that type.
    #[error("Not a wireguard packet, bad type/size.")]
    WgBadTypeOrSize,
    /// IPv4 total packet length exceeds `u16::MAX`.
    #[error("IPv4 packet was larger than {}", u16::MAX)]
    Ipv4TooLarge,
    /// IPv6 payload length exceeds `u16::MAX`.
    #[error("IPv6 payload was larger than {}", u16::MAX)]
    Ipv6PayloadTooLarge,
    /// IPv4 IHL field is smaller than the minimum 5 words.
    #[error("Invalid IHL")]
    InvalidIhl,
    /// IPv4 IHL field exceeds the available packet bytes.
    #[error("IHL larger than header")]
    IhlLargerThanHeader,
}
