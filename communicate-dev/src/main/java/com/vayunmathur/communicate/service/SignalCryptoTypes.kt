package com.vayunmathur.communicate.service

/** Pure-bytes key pair returned by pure-Rust Signal key generation. */
data class KeyPairBytes(
    val publicKey: ByteArray,
    val privateKey: ByteArray,
)

/** Derived GroupsV2 secret params and 32-byte public group identifier. */
data class GroupParamsBytes(
    val secretParams: ByteArray,
    val groupIdentifier: ByteArray,
)

/** Parsed fields of a sealed-sender delivery certificate. */
data class ParsedCertData(
    val serialized: ByteArray,
    val expiration: Long,
    val includesE164: Boolean,
)

/** Header fields extracted from a serialized `PreKeySignalMessage`. */
data class PreKeyHeaderData(
    val registrationId: Int,
    val signedPreKeyId: Int,
    val preKeyId: Int?,
    val identityKeySize: Int,
)

/** Local account identity and registration parameters passed to stateful protocol calls. */
data class ProtocolIdentity(
    val ownAci: String,
    val ownDeviceId: Int,
    val identityPublic: ByteArray,
    val identityPrivate: ByteArray,
    val registrationId: Int,
)

/** Result of encrypting a DM, group, or sealed-sender message. */
data class EncryptedMessageData(
    val ciphertextType: Int,
    val remoteRegistrationId: Int,
    val data: ByteArray,
)

/** Result of decrypting a sealed-sender envelope. */
data class SealedDecryptData(
    val paddedMessage: ByteArray,
    val senderUuid: String,
    val senderDeviceId: Int,
)

/** Pure-bytes pre-key bundle input for [SignalCryptoClient.processPreKeyBundle]. */
data class PreKeyBundleInput(
    val registrationId: Int,
    val preKeyId: Int?,
    val preKeyPublic: ByteArray?,
    val signedPreKeyId: Int,
    val signedPreKeyPublic: ByteArray,
    val signedPreKeySignature: ByteArray,
    val identityKey: ByteArray,
    val kyberPreKeyId: Int,
    val kyberPreKeyPublic: ByteArray,
    val kyberPreKeySignature: ByteArray,
)

/** Decoded CDSI response entry returned from Rust protobuf parsing. */
data class CdsiEntryData(
    val e164: String,
    val aci: String?,
    val pni: String?,
)

/** Merged and decoded CDSI `ClientResponse` frames. */
data class CdsiParsedData(
    val token: ByteArray,
    val debugPermitsUsed: Int,
    val entries: List<CdsiEntryData>,
)

/** Pure-Kotlin exception signalling an untrusted peer identity key. */
class UntrustedIdentityException(
    val name: String,
    message: String = name,
) : Exception(message)

/** Pure-Kotlin exception signalling a missing or invalid pre-key / signed pre-key / Kyber key id. */
class InvalidKeyIdException(message: String) : Exception(message)

/** Pure-Kotlin exception signalling no active Signal session for the peer address. */
class NoSessionException(message: String) : Exception(message)

/** Pure-Kotlin exception signalling a replayed last-resort Kyber pre-key base key. */
class ReusedBaseKeyException(message: String) : Exception(message)

/** Pure-Kotlin exception signalling a replayed last-resort Kyber pre-key base key inside [RawProtocolStore]. */
class ReusedKyberBaseKeyException(message: String) : Exception(message)

/** Pure-Kotlin exception signalling that the CDSI enclave rejected a continuation token (WS close 4101). */
class CdsiInvalidTokenException(message: String) : Exception(message)
