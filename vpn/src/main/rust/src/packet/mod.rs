// VPN core packet — trimmed version of gotatun packet/mod.rs.
// Owned safe Packet<T> wrapper plus IP/WG trait glue.

use std::{
    fmt::{self, Debug},
    marker::PhantomData,
    ops::{Deref, DerefMut},
};

mod decode;
mod ip;
mod ipv4;
mod ipv6;
mod pool;
mod tcp;
mod tcp_header;
mod udp;
mod util;
mod wg;
pub use decode::*;
pub use ip::*;
pub use ipv4::*;
pub use ipv6::*;
pub use pool::*;
#[cfg(test)]
mod coverage_tests;
#[cfg(test)]
mod ip_tests;
#[cfg(test)]
mod ipvx_extra_tests;
#[cfg(test)]
mod protocol_tests;
#[cfg(test)]
mod udp_tests;
#[cfg(test)]
mod util_tests;
#[cfg(test)]
mod wg_tests;
pub use tcp::*;
pub use tcp_header::*;
pub use udp::*;
pub use util::*;
pub use wg::*;

/// Local two-variant sum type replacing the external `either` crate.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Either<L, R> {
    /// Left branch.
    Left(L),
    /// Right branch.
    Right(R),
}

pub struct Packet<Kind: ?Sized = [u8]> {
    pub(crate) inner: PacketInner,
    _kind: PhantomData<Kind>,
}

pub(crate) struct PacketInner {
    pub(crate) buf: Vec<u8>,
    _return_to_pool: Option<ReturnToPool>,
}

impl PacketInner {
    pub(crate) fn advance(&mut self, cnt: usize) {
        let n = cnt.min(self.buf.len());
        let _ = self.buf.drain(..n);
    }
}

impl<T: ?Sized> Packet<T> {
    pub(crate) fn cast<Y: ?Sized>(self) -> Packet<Y> {
        Packet { inner: self.inner, _kind: PhantomData::<Y> }
    }

    pub fn into_bytes(self) -> Packet<[u8]> {
        self.cast()
    }

    pub fn as_bytes(&self) -> &[u8] {
        &self.inner.buf
    }

    pub fn len(&self) -> usize {
        self.inner.buf.len()
    }

    pub fn is_empty(&self) -> bool {
        self.inner.buf.is_empty()
    }

    pub fn as_ptr(&self) -> *const u8 {
        self.inner.buf.as_ptr()
    }

    pub fn overwrite_with<Y: ToPacketBytes + ?Sized>(mut self, payload: &Y) -> Packet<Y::Kind> {
        self.inner.buf.clear();
        payload.write_packet_bytes(&mut self.inner.buf);
        self.cast()
    }
}

impl<T: PacketKind + ?Sized> Packet<T> {
    /// Borrow a safe immutable view of the packet's wire bytes.
    pub fn as_view(&self) -> Option<T::Ref<'_>> {
        T::try_ref_from_bytes(&self.inner.buf).ok()
    }

    /// Borrow a safe mutable view of the packet's wire bytes.
    pub fn as_view_mut(&mut self) -> Option<T::Mut<'_>> {
        T::try_mut_from_bytes(&mut self.inner.buf).ok()
    }
}

impl Packet<[u8]> {
    /// Construct a typed `Packet` by copying the serialized wire bytes of `payload`.
    pub fn copy_from<T: ToPacketBytes + ?Sized>(payload: &T) -> Packet<T::Kind> {
        let mut buf = Vec::new();
        payload.write_packet_bytes(&mut buf);
        Packet { inner: PacketInner { buf, _return_to_pool: None }, _kind: PhantomData }
    }
}

impl AsRef<[u8]> for Packet<[u8]> {
    fn as_ref(&self) -> &[u8] {
        self.inner.buf.as_ref()
    }
}

impl From<Packet<Ipv4<Udp>>> for Packet<Ipv4<[u8]>> {
    fn from(v: Packet<Ipv4<Udp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv6<Udp>>> for Packet<Ipv6<[u8]>> {
    fn from(v: Packet<Ipv6<Udp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv4<Tcp>>> for Packet<Ipv4<[u8]>> {
    fn from(v: Packet<Ipv4<Tcp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv6<Tcp>>> for Packet<Ipv6<[u8]>> {
    fn from(v: Packet<Ipv6<Tcp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv4<Udp>>> for Packet<Ip> {
    fn from(v: Packet<Ipv4<Udp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv6<Udp>>> for Packet<Ip> {
    fn from(v: Packet<Ipv6<Udp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv4<Tcp>>> for Packet<Ip> {
    fn from(v: Packet<Ipv4<Tcp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv6<Tcp>>> for Packet<Ip> {
    fn from(v: Packet<Ipv6<Tcp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv4<[u8]>>> for Packet<Ip> {
    fn from(v: Packet<Ipv4<[u8]>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv6<[u8]>>> for Packet<Ip> {
    fn from(v: Packet<Ipv6<[u8]>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv4<Udp>>> for Packet<[u8]> {
    fn from(v: Packet<Ipv4<Udp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv6<Udp>>> for Packet<[u8]> {
    fn from(v: Packet<Ipv6<Udp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv4<Tcp>>> for Packet<[u8]> {
    fn from(v: Packet<Ipv4<Tcp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv6<Tcp>>> for Packet<[u8]> {
    fn from(v: Packet<Ipv6<Tcp>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv4<[u8]>>> for Packet<[u8]> {
    fn from(v: Packet<Ipv4<[u8]>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ipv6<[u8]>>> for Packet<[u8]> {
    fn from(v: Packet<Ipv6<[u8]>>) -> Self {
        v.cast()
    }
}
impl From<Packet<Ip>> for Packet<[u8]> {
    fn from(v: Packet<Ip>) -> Self {
        v.cast()
    }
}
impl From<Packet<WgData>> for Packet<[u8]> {
    fn from(v: Packet<WgData>) -> Self {
        v.cast()
    }
}
impl From<Packet<WgHandshakeInit>> for Packet<[u8]> {
    fn from(v: Packet<WgHandshakeInit>) -> Self {
        v.cast()
    }
}
impl From<Packet<WgHandshakeResp>> for Packet<[u8]> {
    fn from(v: Packet<WgHandshakeResp>) -> Self {
        v.cast()
    }
}
impl From<Packet<WgCookieReply>> for Packet<[u8]> {
    fn from(v: Packet<WgCookieReply>) -> Self {
        v.cast()
    }
}

impl Default for Packet<[u8]> {
    fn default() -> Self {
        Self { inner: PacketInner { buf: Vec::new(), _return_to_pool: None }, _kind: PhantomData }
    }
}

impl Packet<[u8]> {
    pub fn new_from_pool(return_to_pool: ReturnToPool, bytes: Vec<u8>) -> Self {
        Self {
            inner: PacketInner { buf: bytes, _return_to_pool: Some(return_to_pool) },
            _kind: PhantomData::<[u8]>,
        }
    }

    pub fn from_bytes(bytes: Vec<u8>) -> Self {
        Self {
            inner: PacketInner { buf: bytes, _return_to_pool: None },
            _kind: PhantomData::<[u8]>,
        }
    }

    pub fn truncate(&mut self, new_len: usize) {
        self.inner.buf.truncate(new_len);
    }

    pub fn buf_mut(&mut self) -> &mut Vec<u8> {
        &mut self.inner.buf
    }

    pub fn buf(&self) -> &[u8] {
        &self.inner.buf
    }

    pub fn try_into_ip(self) -> Result<Packet<Ip>, PacketError> {
        let decoder = IpDecoder { version: false, min_length: true };
        Ok(decoder.decode_owned(self)?)
    }

    pub fn try_into_ipvx(self) -> Result<Either<Packet<Ipv4>, Packet<Ipv6>>, PacketError> {
        self.try_into_ip()?.try_into_ipvx()
    }
}

impl Packet<Ip> {
    pub fn version(&self) -> u8 {
        self.as_view().map(|v| v.version()).unwrap_or(0)
    }

    pub fn try_into_ipvx(self) -> Result<Either<Packet<Ipv4>, Packet<Ipv6>>, PacketError> {
        match self.version() {
            4 => {
                let decoder =
                    Ipv4Decoder { checksum: false, version: false, ..Ipv4Decoder::CHECK_ALL };
                Ok(decoder.decode_owned(self).map(Either::Left)?)
            }
            6 => {
                let decoder = Ipv6Decoder { version: false, ..Ipv6Decoder::CHECK_ALL };
                Ok(decoder.decode_owned(self).map(Either::Right)?)
            }
            v => Err(PacketError::BadIpVersion(v)),
        }
    }
}

impl<T: PacketKind + ?Sized> Packet<Ipv4<T>> {
    pub fn into_payload(mut self) -> Packet<T> {
        self.inner.advance(Ipv4Header::LEN);
        self.cast::<T>()
    }
}

impl<T: PacketKind + ?Sized> Packet<Ipv6<T>> {
    pub fn into_payload(mut self) -> Packet<T> {
        self.inner.advance(Ipv6Header::LEN);
        self.cast::<T>()
    }
}

impl<T: PacketKind + ?Sized> Packet<Udp<T>> {
    pub fn into_payload(mut self) -> Packet<T> {
        self.inner.advance(UdpHeader::LEN);
        self.cast::<T>()
    }
}

impl Deref for Packet<[u8]> {
    type Target = [u8];

    fn deref(&self) -> &Self::Target {
        &self.inner.buf
    }
}

impl DerefMut for Packet<[u8]> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner.buf
    }
}

#[cfg(test)]
impl<Kind: ?Sized> Clone for Packet<Kind> {
    fn clone(&self) -> Self {
        Self {
            inner: PacketInner { buf: self.inner.buf.clone(), _return_to_pool: None },
            _kind: PhantomData,
        }
    }
}

impl Debug for Packet<[u8]> {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.debug_tuple("Packet").field(&self.as_bytes()).finish()
    }
}
