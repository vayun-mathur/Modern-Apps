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

#![deny(clippy::unwrap_used)]

use std::fmt::{self, Debug};
use std::marker::PhantomData;

use bytes::BytesMut;

use crate::packet::util::{read_array, read_u32_le, read_u64_le, read_u8, write_slice};
use crate::packet::{
    ByteView, ByteViewMut, DecodeError, Packet, PacketError, PacketKind, ToPacketBytes,
};

/// An owned WireGuard [`Packet`] whose [`WgPacketType`] is known. See [`Packet::try_into_wg`].
pub enum WgKind {
    /// An owned [`WgHandshakeInit`] packet.
    HandshakeInit(Packet<WgHandshakeInit>),
    /// An owned [`WgHandshakeResp`] packet.
    HandshakeResp(Packet<WgHandshakeResp>),
    /// An owned [`WgCookieReply`] packet.
    CookieReply(Packet<WgCookieReply>),
    /// An owned [`WgData`] packet.
    Data(Packet<WgData>),
}

impl Debug for WgKind {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::HandshakeInit(_) => f.debug_tuple("HandshakeInit").finish(),
            Self::HandshakeResp(_) => f.debug_tuple("HandshakeResp").finish(),
            Self::CookieReply(_) => f.debug_tuple("CookieReply").finish(),
            Self::Data(_) => f.debug_tuple("Data").finish(),
        }
    }
}

impl From<Packet<WgHandshakeInit>> for WgKind {
    fn from(p: Packet<WgHandshakeInit>) -> Self {
        WgKind::HandshakeInit(p)
    }
}

impl From<Packet<WgHandshakeResp>> for WgKind {
    fn from(p: Packet<WgHandshakeResp>) -> Self {
        WgKind::HandshakeResp(p)
    }
}

impl From<Packet<WgCookieReply>> for WgKind {
    fn from(p: Packet<WgCookieReply>) -> Self {
        WgKind::CookieReply(p)
    }
}

impl From<Packet<WgData>> for WgKind {
    fn from(p: Packet<WgData>) -> Self {
        WgKind::Data(p)
    }
}

impl From<WgKind> for Packet {
    fn from(kind: WgKind) -> Self {
        match kind {
            WgKind::HandshakeInit(packet) => packet.into_bytes(),
            WgKind::HandshakeResp(packet) => packet.into_bytes(),
            WgKind::CookieReply(packet) => packet.into_bytes(),
            WgKind::Data(packet) => packet.into_bytes(),
        }
    }
}

/// The first byte of a WireGuard packet. This identifies its type.
#[derive(PartialEq, Eq, Clone, Copy)]
pub struct WgPacketType(pub u8);

impl WgPacketType {
    #![allow(non_upper_case_globals)]

    /// The type discriminant of a [`WgHandshakeInit`] packet.
    pub const HandshakeInit: WgPacketType = WgPacketType(1);
    /// The type discriminant of a [`WgHandshakeResp`] packet.
    pub const HandshakeResp: WgPacketType = WgPacketType(2);
    /// The type discriminant of a [`WgCookieReply`] packet.
    pub const CookieReply: WgPacketType = WgPacketType(3);
    /// The type discriminant of a [`WgData`] packet.
    pub const Data: WgPacketType = WgPacketType(4);
}

/// Header of [`WgData`].
/// See section 5.4.6 of the [whitepaper](https://www.wireguard.com/papers/wireguard.pdf).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct WgDataHeader {
    packet_type: WgPacketType,
    /// An integer that identifies the WireGuard session for the receiving peer.
    pub receiver_idx: u32,
    /// A counter that must be incremented for every data packet to prevent replay attacks.
    pub counter: u64,
}

impl WgDataHeader {
    /// Header length in bytes.
    pub const LEN: usize = 16;

    /// Construct a [`WgDataHeader`] where all fields except `packet_type` are zeroed.
    pub const fn new() -> Self {
        Self { packet_type: WgPacketType::Data, receiver_idx: 0, counter: 0 }
    }

    /// Set `receiver_idx`.
    pub const fn with_receiver_idx(mut self, receiver_idx: u32) -> Self {
        self.receiver_idx = receiver_idx;
        self
    }

    /// Set `counter`.
    pub const fn with_counter(mut self, counter: u64) -> Self {
        self.counter = counter;
        self
    }

    /// Parse a [`WgDataHeader`] from the leading 16 bytes of `bytes`.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        let packet_type = WgPacketType(read_u8(bytes, 0).ok_or(DecodeError::InvalidSourceSize)?);
        let receiver_idx = read_u32_le(bytes, 4).ok_or(DecodeError::InvalidSourceSize)?;
        let counter = read_u64_le(bytes, 8).ok_or(DecodeError::InvalidSourceSize)?;
        Ok(Self { packet_type, receiver_idx, counter })
    }

    /// Serialize to 16 little-endian wire bytes.
    pub const fn to_bytes(self) -> [u8; Self::LEN] {
        let [r0, r1, r2, r3] = self.receiver_idx.to_le_bytes();
        let [c0, c1, c2, c3, c4, c5, c6, c7] = self.counter.to_le_bytes();
        [self.packet_type.0, 0, 0, 0, r0, r1, r2, r3, c0, c1, c2, c3, c4, c5, c6, c7]
    }

    /// Write this header into the leading 16 bytes of `dst`.
    pub fn write_to(&self, dst: &mut [u8]) -> Result<(), DecodeError> {
        write_slice(dst, 0, &self.to_bytes()).ok_or(DecodeError::InvalidSourceSize)
    }
}

impl Default for WgDataHeader {
    fn default() -> Self {
        Self::new()
    }
}

/// Marker type for a WireGuard transport data packet (`header` + encrypted payload + 16-byte tag).
pub struct WgData;

/// Immutable borrowed view over a WireGuard transport data packet.
#[derive(Clone, Copy)]
pub struct WgDataRef<'a> {
    bytes: &'a [u8],
}

/// Mutable borrowed view over a WireGuard transport data packet.
pub struct WgDataMut<'a> {
    bytes: &'a mut [u8],
}

impl<'a> ByteView<'a> for WgDataRef<'a> {
    #[inline]
    fn as_bytes_ref(self) -> &'a [u8] {
        self.bytes
    }
}

impl<'a> ByteViewMut<'a> for WgDataMut<'a> {
    #[inline]
    fn as_bytes(&self) -> &[u8] {
        self.bytes
    }

    #[inline]
    fn into_bytes_mut(self) -> &'a mut [u8] {
        self.bytes
    }
}

impl PacketKind for WgData {
    type Ref<'a> = WgDataRef<'a>;
    type Mut<'a> = WgDataMut<'a>;
    const MIN_LEN: usize = WgData::OVERHEAD;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<WgDataRef<'_>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(WgDataRef { bytes })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<WgDataMut<'_>, DecodeError> {
        if bytes.len() < Self::MIN_LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(WgDataMut { bytes })
    }
}

impl WgData {
    /// Data packet overhead: header and tag, `16+16` bytes.
    pub const OVERHEAD: usize = WgDataHeader::LEN + WgData::TAG_LEN;
    /// Length of the trailing `tag` field, in bytes.
    pub const TAG_LEN: usize = 16;
}

impl Packet<WgData> {
    /// Decode the 16-byte WireGuard data header.
    pub fn header(&self) -> WgDataHeader {
        WgDataHeader::from_bytes(self.as_bytes()).unwrap_or_default()
    }

    /// Return the session receiver index.
    pub fn receiver_idx(&self) -> u32 {
        read_u32_le(self.as_bytes(), 4).unwrap_or(0)
    }

    /// Return the 64-bit transport counter.
    pub fn counter(&self) -> u64 {
        read_u64_le(self.as_bytes(), 8).unwrap_or(0)
    }

    /// Return the encrypted encapsulated payload without the trailing 16-byte tag.
    pub fn encrypted_encapsulated_packet(&self) -> &[u8] {
        let end = self.len().saturating_sub(WgData::TAG_LEN);
        self.as_bytes().get(WgDataHeader::LEN..end).unwrap_or(&[])
    }

    /// Return a mutable slice of the encrypted encapsulated payload without the trailing tag.
    pub fn encrypted_encapsulated_packet_mut(&mut self) -> &mut [u8] {
        let end = self.len().saturating_sub(WgData::TAG_LEN);
        self.inner.buf.get_mut(WgDataHeader::LEN..end).unwrap_or(&mut [])
    }

    /// Return a mutable slice of the encrypted payload plus trailing 16-byte authentication tag.
    pub fn encrypted_encapsulated_packet_and_tag_mut(&mut self) -> &mut [u8] {
        self.inner.buf.get_mut(WgDataHeader::LEN..).unwrap_or(&mut [])
    }

    /// Return the trailing 16-byte Poly1305 authentication tag.
    pub fn tag(&self) -> &[u8] {
        let start = self.len().saturating_sub(WgData::TAG_LEN);
        self.as_bytes().get(start..).unwrap_or(&[])
    }

    /// Return true if the encapsulated payload has zero bytes (keepalive packet).
    pub fn is_payload_empty(&self) -> bool {
        self.len() <= WgData::OVERHEAD
    }

    /// Keepalive packets are data packets with no payload.
    pub fn is_keepalive(&self) -> bool {
        self.is_payload_empty()
    }
}

/// An encrypted value with an attached 16-byte Poly1305 authentication tag.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct EncryptedWithTag<T> {
    /// The encrypted value.
    pub encrypted: T,
    /// The Poly1305 authentication tag attached to `encrypted`.
    pub tag: [u8; 16],
}

macro_rules! impl_encrypted_with_tag_array {
    ($n:literal, $total:literal) => {
        impl EncryptedWithTag<[u8; $n]> {
            /// Construct a zeroed value.
            pub const fn new_zeroed() -> Self {
                Self { encrypted: [0u8; $n], tag: [0u8; 16] }
            }

            /// Serialize `encrypted || tag` to wire bytes.
            pub fn to_bytes(self) -> [u8; $total] {
                let mut out = [0u8; $total];
                let _ = write_slice(&mut out, 0, &self.encrypted);
                let _ = write_slice(&mut out, $n, &self.tag);
                out
            }

            /// Construct from a contiguous `encrypted || tag` wire array.
            pub fn from_array(raw: [u8; $total]) -> Self {
                let encrypted = read_array::<$n>(&raw, 0).unwrap_or([0u8; $n]);
                let tag = read_array::<16>(&raw, $n).unwrap_or([0u8; 16]);
                Self { encrypted, tag }
            }

            /// Parse `encrypted || tag` from `src`.
            pub fn from_bytes(src: &[u8]) -> Result<Self, DecodeError> {
                let encrypted = read_array::<$n>(src, 0).ok_or(DecodeError::InvalidSourceSize)?;
                let tag = read_array::<16>(src, $n).ok_or(DecodeError::InvalidSourceSize)?;
                Ok(Self { encrypted, tag })
            }
        }
    };
}

impl_encrypted_with_tag_array!(32, 48);
impl_encrypted_with_tag_array!(12, 28);
impl_encrypted_with_tag_array!(16, 32);

impl EncryptedWithTag<()> {
    /// Construct a zeroed empty encrypted tag.
    pub const fn new_zeroed() -> Self {
        Self { encrypted: (), tag: [0u8; 16] }
    }

    /// Serialize the 16-byte tag to wire bytes.
    pub const fn to_bytes(self) -> [u8; 16] {
        self.tag
    }

    /// Construct from a 16-byte tag array.
    pub const fn from_array(tag: [u8; 16]) -> Self {
        Self { encrypted: (), tag }
    }

    /// Parse a 16-byte tag from `src`.
    pub fn from_bytes(src: &[u8]) -> Result<Self, DecodeError> {
        let tag = read_array::<16>(src, 0).ok_or(DecodeError::InvalidSourceSize)?;
        Ok(Self { encrypted: (), tag })
    }
}

/// Borrowed immutable view over a fixed-size WireGuard control packet.
pub struct WgFixedRef<'a, P> {
    bytes: &'a [u8],
    _kind: PhantomData<P>,
}

impl<P> Clone for WgFixedRef<'_, P> {
    fn clone(&self) -> Self {
        *self
    }
}

impl<P> Copy for WgFixedRef<'_, P> {}

/// Borrowed mutable view over a fixed-size WireGuard control packet.
pub struct WgFixedMut<'a, P> {
    bytes: &'a mut [u8],
    _kind: PhantomData<P>,
}

impl<'a, P> ByteView<'a> for WgFixedRef<'a, P> {
    #[inline]
    fn as_bytes_ref(self) -> &'a [u8] {
        self.bytes
    }
}

impl<'a, P> ByteViewMut<'a> for WgFixedMut<'a, P> {
    #[inline]
    fn as_bytes(&self) -> &[u8] {
        self.bytes
    }

    #[inline]
    fn into_bytes_mut(self) -> &'a mut [u8] {
        self.bytes
    }
}

/// Trait for fields common to both [`WgHandshakeInit`] and [`WgHandshakeResp`].
pub trait WgHandshakeBase: PacketKind + Sized {
    /// Length of the handshake packet, in bytes.
    const LEN: usize;
    /// Offset of the `mac1` field.
    const MAC1_OFF: usize;
    /// Offset of the `mac2` field.
    const MAC2_OFF: usize;
    /// Fixed-size wire byte representation.
    type WireBytes: AsRef<[u8]>;

    /// Serialize to wire bytes.
    fn to_bytes(&self) -> Self::WireBytes;
    /// Parse from wire bytes.
    fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError>;
    /// Get `sender_idx`.
    fn sender_idx(&self) -> u32;
    /// Get a mutable reference to `mac1`.
    fn mac1_mut(&mut self) -> &mut [u8; 16];
    /// Get a mutable reference to `mac2`.
    fn mac2_mut(&mut self) -> &mut [u8; 16];
    /// Get `mac1`.
    fn mac1(&self) -> &[u8; 16];
    /// Get `mac2`.
    fn mac2(&self) -> &[u8; 16];
}

impl<P: WgHandshakeBase> Packet<P> {
    /// Parse the owned wire buffer into the concrete handshake struct `P`.
    pub fn parse(&self) -> Result<P, DecodeError> {
        P::from_bytes(self.as_bytes())
    }

    /// Return the little-endian `sender_idx` at offset 4.
    pub fn sender_idx(&self) -> u32 {
        read_u32_le(self.as_bytes(), 4).unwrap_or(0)
    }

    /// Return the 16-byte `mac1` slice.
    pub fn mac1(&self) -> &[u8] {
        self.as_bytes().get(P::MAC1_OFF..P::MAC1_OFF + 16).unwrap_or(&[])
    }

    /// Return the 16-byte `mac2` slice.
    pub fn mac2(&self) -> &[u8] {
        self.as_bytes().get(P::MAC2_OFF..P::MAC2_OFF + 16).unwrap_or(&[])
    }

    /// Overwrite `mac1` in place.
    pub fn set_mac1(&mut self, mac: [u8; 16]) {
        let _ = write_slice(&mut self.inner.buf, P::MAC1_OFF, &mac);
    }

    /// Overwrite `mac2` in place.
    pub fn set_mac2(&mut self, mac: [u8; 16]) {
        let _ = write_slice(&mut self.inner.buf, P::MAC2_OFF, &mac);
    }

    /// Return the slice of wire bytes preceding `mac1`.
    pub fn until_mac1(&self) -> &[u8] {
        self.as_bytes().get(..P::MAC1_OFF).unwrap_or(&[])
    }

    /// Return the slice of wire bytes preceding `mac2`.
    pub fn until_mac2(&self) -> &[u8] {
        self.as_bytes().get(..P::MAC2_OFF).unwrap_or(&[])
    }
}

include!("wg_part1.rs");
