/// WireGuard handshake initialization packet.
/// See section 5.4.2 of the [whitepaper](https://www.wireguard.com/papers/wireguard.pdf).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct WgHandshakeInit {
    packet_type: WgPacketType,
    /// An integer that identifies the WireGuard session for the initiating peer.
    pub sender_idx: u32,
    /// Ephemeral public key of the initiating peer.
    pub unencrypted_ephemeral: [u8; 32],
    /// Encrypted static public key.
    pub encrypted_static: EncryptedWithTag<[u8; 32]>,
    /// A TAI64N timestamp. Used to avoid replay attacks.
    pub timestamp: EncryptedWithTag<[u8; 12]>,
    /// Message authentication code 1.
    pub mac1: [u8; 16],
    /// Message authentication code 2.
    pub mac2: [u8; 16],
}

impl WgHandshakeInit {
    /// Length of the packet, in bytes.
    pub const LEN: usize = 148;
    /// Byte offset of `mac1`.
    pub const MAC1_OFF: usize = 116;
    /// Byte offset of `mac2`.
    pub const MAC2_OFF: usize = 132;

    /// Construct a [`WgHandshakeInit`] where all fields except `packet_type` are zeroed.
    pub const fn new() -> Self {
        Self {
            packet_type: WgPacketType::HandshakeInit,
            sender_idx: 0,
            unencrypted_ephemeral: [0u8; 32],
            encrypted_static: EncryptedWithTag::<[u8; 32]>::new_zeroed(),
            timestamp: EncryptedWithTag::<[u8; 12]>::new_zeroed(),
            mac1: [0u8; 16],
            mac2: [0u8; 16],
        }
    }

    /// Serialize to 148 wire bytes.
    pub fn to_bytes(&self) -> [u8; Self::LEN] {
        let mut out = [0u8; Self::LEN];
        let _ = write_slice(&mut out, 0, &[self.packet_type.0, 0, 0, 0]);
        let _ = write_slice(&mut out, 4, &self.sender_idx.to_le_bytes());
        let _ = write_slice(&mut out, 8, &self.unencrypted_ephemeral);
        let _ = write_slice(&mut out, 40, &self.encrypted_static.to_bytes());
        let _ = write_slice(&mut out, 88, &self.timestamp.to_bytes());
        let _ = write_slice(&mut out, Self::MAC1_OFF, &self.mac1);
        let _ = write_slice(&mut out, Self::MAC2_OFF, &self.mac2);
        out
    }

    /// Parse from a 148-byte wire slice.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        if bytes.len() != Self::LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        let packet_type = WgPacketType(read_u8(bytes, 0).ok_or(DecodeError::InvalidSourceSize)?);
        let sender_idx = read_u32_le(bytes, 4).ok_or(DecodeError::InvalidSourceSize)?;
        let unencrypted_ephemeral =
            read_array::<32>(bytes, 8).ok_or(DecodeError::InvalidSourceSize)?;
        let encrypted_static = EncryptedWithTag::<[u8; 32]>::from_bytes(
            bytes.get(40..88).ok_or(DecodeError::InvalidSourceSize)?,
        )?;
        let timestamp = EncryptedWithTag::<[u8; 12]>::from_bytes(
            bytes.get(88..116).ok_or(DecodeError::InvalidSourceSize)?,
        )?;
        let mac1 = read_array::<16>(bytes, Self::MAC1_OFF).ok_or(DecodeError::InvalidSourceSize)?;
        let mac2 = read_array::<16>(bytes, Self::MAC2_OFF).ok_or(DecodeError::InvalidSourceSize)?;
        Ok(Self {
            packet_type,
            sender_idx,
            unencrypted_ephemeral,
            encrypted_static,
            timestamp,
            mac1,
            mac2,
        })
    }
}

impl PacketKind for WgHandshakeInit {
    type Ref<'a> = WgFixedRef<'a, Self>;
    type Mut<'a> = WgFixedMut<'a, Self>;
    const MIN_LEN: usize = Self::LEN;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<Self::Ref<'_>, DecodeError> {
        if bytes.len() != Self::LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(WgFixedRef { bytes, _kind: PhantomData })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<Self::Mut<'_>, DecodeError> {
        if bytes.len() != Self::LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(WgFixedMut { bytes, _kind: PhantomData })
    }
}

impl ToPacketBytes for WgHandshakeInit {
    type Kind = Self;

    fn write_packet_bytes(&self, out: &mut BytesMut) {
        out.extend_from_slice(&self.to_bytes());
    }
}

impl WgHandshakeBase for WgHandshakeInit {
    const LEN: usize = Self::LEN;
    const MAC1_OFF: usize = Self::MAC1_OFF;
    const MAC2_OFF: usize = Self::MAC2_OFF;
    type WireBytes = [u8; Self::LEN];

    fn to_bytes(&self) -> Self::WireBytes {
        WgHandshakeInit::to_bytes(self)
    }

    fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        WgHandshakeInit::from_bytes(bytes)
    }

    fn sender_idx(&self) -> u32 {
        self.sender_idx
    }

    fn mac1_mut(&mut self) -> &mut [u8; 16] {
        &mut self.mac1
    }

    fn mac2_mut(&mut self) -> &mut [u8; 16] {
        &mut self.mac2
    }

    fn mac1(&self) -> &[u8; 16] {
        &self.mac1
    }

    fn mac2(&self) -> &[u8; 16] {
        &self.mac2
    }
}

impl Default for WgHandshakeInit {
    fn default() -> Self {
        Self::new()
    }
}

/// WireGuard handshake response packet.
/// See section 5.4.3 of the [whitepaper](https://www.wireguard.com/papers/wireguard.pdf).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct WgHandshakeResp {
    packet_type: WgPacketType,
    /// An integer that identifies the WireGuard session for the responding peer.
    pub sender_idx: u32,
    /// An integer that identifies the WireGuard session for the initiating peer.
    pub receiver_idx: u32,
    /// Ephemeral public key of the responding peer.
    pub unencrypted_ephemeral: [u8; 32],
    /// A Poly1305 authentication tag generated from an empty message.
    pub encrypted_nothing: EncryptedWithTag<()>,
    /// Message authentication code 1.
    pub mac1: [u8; 16],
    /// Message authentication code 2.
    pub mac2: [u8; 16],
}

impl WgHandshakeResp {
    /// Length of the packet, in bytes.
    pub const LEN: usize = 92;
    /// Byte offset of `mac1`.
    pub const MAC1_OFF: usize = 60;
    /// Byte offset of `mac2`.
    pub const MAC2_OFF: usize = 76;

    /// Construct a [`WgHandshakeResp`].
    pub const fn new(sender_idx: u32, receiver_idx: u32, unencrypted_ephemeral: [u8; 32]) -> Self {
        Self {
            packet_type: WgPacketType::HandshakeResp,
            sender_idx,
            receiver_idx,
            unencrypted_ephemeral,
            encrypted_nothing: EncryptedWithTag::<()>::new_zeroed(),
            mac1: [0u8; 16],
            mac2: [0u8; 16],
        }
    }

    /// Serialize to 92 wire bytes.
    pub fn to_bytes(&self) -> [u8; Self::LEN] {
        let mut out = [0u8; Self::LEN];
        let _ = write_slice(&mut out, 0, &[self.packet_type.0, 0, 0, 0]);
        let _ = write_slice(&mut out, 4, &self.sender_idx.to_le_bytes());
        let _ = write_slice(&mut out, 8, &self.receiver_idx.to_le_bytes());
        let _ = write_slice(&mut out, 12, &self.unencrypted_ephemeral);
        let _ = write_slice(&mut out, 44, &self.encrypted_nothing.to_bytes());
        let _ = write_slice(&mut out, Self::MAC1_OFF, &self.mac1);
        let _ = write_slice(&mut out, Self::MAC2_OFF, &self.mac2);
        out
    }

    /// Parse from a 92-byte wire slice.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        if bytes.len() != Self::LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        let packet_type = WgPacketType(read_u8(bytes, 0).ok_or(DecodeError::InvalidSourceSize)?);
        let sender_idx = read_u32_le(bytes, 4).ok_or(DecodeError::InvalidSourceSize)?;
        let receiver_idx = read_u32_le(bytes, 8).ok_or(DecodeError::InvalidSourceSize)?;
        let unencrypted_ephemeral =
            read_array::<32>(bytes, 12).ok_or(DecodeError::InvalidSourceSize)?;
        let encrypted_nothing = EncryptedWithTag::<()>::from_bytes(
            bytes.get(44..60).ok_or(DecodeError::InvalidSourceSize)?,
        )?;
        let mac1 = read_array::<16>(bytes, Self::MAC1_OFF).ok_or(DecodeError::InvalidSourceSize)?;
        let mac2 = read_array::<16>(bytes, Self::MAC2_OFF).ok_or(DecodeError::InvalidSourceSize)?;
        Ok(Self {
            packet_type,
            sender_idx,
            receiver_idx,
            unencrypted_ephemeral,
            encrypted_nothing,
            mac1,
            mac2,
        })
    }
}

impl PacketKind for WgHandshakeResp {
    type Ref<'a> = WgFixedRef<'a, Self>;
    type Mut<'a> = WgFixedMut<'a, Self>;
    const MIN_LEN: usize = Self::LEN;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<Self::Ref<'_>, DecodeError> {
        if bytes.len() != Self::LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(WgFixedRef { bytes, _kind: PhantomData })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<Self::Mut<'_>, DecodeError> {
        if bytes.len() != Self::LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(WgFixedMut { bytes, _kind: PhantomData })
    }
}

impl ToPacketBytes for WgHandshakeResp {
    type Kind = Self;

    fn write_packet_bytes(&self, out: &mut BytesMut) {
        out.extend_from_slice(&self.to_bytes());
    }
}

impl WgHandshakeBase for WgHandshakeResp {
    const LEN: usize = Self::LEN;
    const MAC1_OFF: usize = Self::MAC1_OFF;
    const MAC2_OFF: usize = Self::MAC2_OFF;
    type WireBytes = [u8; Self::LEN];

    fn to_bytes(&self) -> Self::WireBytes {
        WgHandshakeResp::to_bytes(self)
    }

    fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        WgHandshakeResp::from_bytes(bytes)
    }

    fn sender_idx(&self) -> u32 {
        self.sender_idx
    }

    fn mac1_mut(&mut self) -> &mut [u8; 16] {
        &mut self.mac1
    }

    fn mac2_mut(&mut self) -> &mut [u8; 16] {
        &mut self.mac2
    }

    fn mac1(&self) -> &[u8; 16] {
        &self.mac1
    }

    fn mac2(&self) -> &[u8; 16] {
        &self.mac2
    }
}

/// WireGuard cookie reply packet.
/// See section 5.4.7 of the [whitepaper](https://www.wireguard.com/papers/wireguard.pdf).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct WgCookieReply {
    packet_type: WgPacketType,
    /// An integer that identifies the WireGuard session for the handshake-initiating peer.
    pub receiver_idx: u32,
    /// Number only used once.
    pub nonce: [u8; 24],
    /// An encrypted 16-byte cookie value plus 16-byte Poly1305 tag.
    pub encrypted_cookie: EncryptedWithTag<[u8; 16]>,
}

impl WgCookieReply {
    /// Length of the packet, in bytes.
    pub const LEN: usize = 64;

    /// Construct a [`WgCookieReply`] where all fields except `packet_type` are zeroed.
    pub const fn new() -> Self {
        Self {
            packet_type: WgPacketType::CookieReply,
            receiver_idx: 0,
            nonce: [0u8; 24],
            encrypted_cookie: EncryptedWithTag::<[u8; 16]>::new_zeroed(),
        }
    }

    /// Serialize to 64 wire bytes.
    pub fn to_bytes(&self) -> [u8; Self::LEN] {
        let mut out = [0u8; Self::LEN];
        let _ = write_slice(&mut out, 0, &[self.packet_type.0, 0, 0, 0]);
        let _ = write_slice(&mut out, 4, &self.receiver_idx.to_le_bytes());
        let _ = write_slice(&mut out, 8, &self.nonce);
        let _ = write_slice(&mut out, 32, &self.encrypted_cookie.to_bytes());
        out
    }

    /// Parse from a 64-byte wire slice.
    pub fn from_bytes(bytes: &[u8]) -> Result<Self, DecodeError> {
        if bytes.len() != Self::LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        let packet_type = WgPacketType(read_u8(bytes, 0).ok_or(DecodeError::InvalidSourceSize)?);
        let receiver_idx = read_u32_le(bytes, 4).ok_or(DecodeError::InvalidSourceSize)?;
        let nonce = read_array::<24>(bytes, 8).ok_or(DecodeError::InvalidSourceSize)?;
        let encrypted_cookie = EncryptedWithTag::<[u8; 16]>::from_bytes(
            bytes.get(32..64).ok_or(DecodeError::InvalidSourceSize)?,
        )?;
        Ok(Self { packet_type, receiver_idx, nonce, encrypted_cookie })
    }
}

impl PacketKind for WgCookieReply {
    type Ref<'a> = WgFixedRef<'a, Self>;
    type Mut<'a> = WgFixedMut<'a, Self>;
    const MIN_LEN: usize = Self::LEN;

    fn try_ref_from_bytes(bytes: &[u8]) -> Result<Self::Ref<'_>, DecodeError> {
        if bytes.len() != Self::LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(WgFixedRef { bytes, _kind: PhantomData })
    }

    fn try_mut_from_bytes(bytes: &mut [u8]) -> Result<Self::Mut<'_>, DecodeError> {
        if bytes.len() != Self::LEN {
            return Err(DecodeError::InvalidSourceSize);
        }
        Ok(WgFixedMut { bytes, _kind: PhantomData })
    }
}

impl ToPacketBytes for WgCookieReply {
    type Kind = Self;

    fn write_packet_bytes(&self, out: &mut BytesMut) {
        out.extend_from_slice(&self.to_bytes());
    }
}

impl Packet<WgCookieReply> {
    /// Parse the owned wire buffer into a [`WgCookieReply`].
    pub fn parse(&self) -> Result<WgCookieReply, DecodeError> {
        WgCookieReply::from_bytes(self.as_bytes())
    }
}

impl Default for WgCookieReply {
    fn default() -> Self {
        Self::new()
    }
}

impl Packet {
    /// Try to classify and wrap a raw packet as a typed WireGuard packet while checking type and
    /// byte length.
    pub fn try_into_wg(self) -> Result<WgKind, PacketError> {
        let packet_type = WgPacketType(*self.as_bytes().first().ok_or(PacketError::WgTooSmall)?);
        let len = self.as_bytes().len();
        match (packet_type, len) {
            (WgPacketType::HandshakeInit, WgHandshakeInit::LEN) => {
                Ok(WgKind::HandshakeInit(self.cast()))
            }
            (WgPacketType::HandshakeResp, WgHandshakeResp::LEN) => {
                Ok(WgKind::HandshakeResp(self.cast()))
            }
            (WgPacketType::CookieReply, WgCookieReply::LEN) => Ok(WgKind::CookieReply(self.cast())),
            (WgPacketType::Data, WgData::OVERHEAD..) => Ok(WgKind::Data(self.cast())),
            _ => Err(PacketError::WgBadTypeOrSize),
        }
    }
}

impl Debug for WgPacketType {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let name = match *self {
            WgPacketType::HandshakeInit => "HandshakeInit",
            WgPacketType::HandshakeResp => "HandshakeResp",
            WgPacketType::CookieReply => "CookieReply",
            WgPacketType::Data => "Data",
            WgPacketType(t) => return Debug::fmt(&t, f),
        };
        f.debug_tuple(name).finish()
    }
}
