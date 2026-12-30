package com.vayunmathur.communicate.service

import android.os.Build
import android.os.IBinder
import android.os.Parcel

/**
 * Shared Binder protocol constants, status codes, and pure-Kotlin DTOs for isolating
 * `libsignal-android` in [SignalCryptoIsolatedService] and [SignalNetProcessService].
 */
internal object SignalCryptoProtocol {
    const val CRYPTO_DESCRIPTOR = "com.vayunmathur.communicate.service.ISignalCrypto"
    const val STORE_DESCRIPTOR = "com.vayunmathur.communicate.service.IRawProtocolStore"
    const val NET_DESCRIPTOR = "com.vayunmathur.communicate.service.ISignalNet"

    const val STATUS_OK = 0
    const val STATUS_UNTRUSTED_IDENTITY = 1
    const val STATUS_INVALID_KEY_ID = 2
    const val STATUS_NO_SESSION = 3
    const val STATUS_REUSED_BASE_KEY = 4
    const val STATUS_ILLEGAL_ARGUMENT = 5
    const val STATUS_ERROR = 6

    const val NET_STATUS_OK = 0
    const val NET_STATUS_INVALID_TOKEN = 1
    const val NET_STATUS_ERROR = 2

    const val TX_GENERATE_IDENTITY_KEY_PAIR = IBinder.FIRST_CALL_TRANSACTION + 0
    const val TX_GENERATE_EC_KEY_PAIR = IBinder.FIRST_CALL_TRANSACTION + 1
    const val TX_EC_SIGN = IBinder.FIRST_CALL_TRANSACTION + 2
    const val TX_EC_VERIFY = IBinder.FIRST_CALL_TRANSACTION + 3
    const val TX_EC_RAW_PUBLIC_KEY_BYTES = IBinder.FIRST_CALL_TRANSACTION + 4
    const val TX_VERIFY_ALTERNATE_IDENTITY = IBinder.FIRST_CALL_TRANSACTION + 5
    const val TX_GENERATE_KYBER1024_KEY_PAIR = IBinder.FIRST_CALL_TRANSACTION + 6
    const val TX_COMPUTE_SAFETY_NUMBER = IBinder.FIRST_CALL_TRANSACTION + 7
    const val TX_DERIVE_GROUP_SECRET_PARAMS = IBinder.FIRST_CALL_TRANSACTION + 8
    const val TX_ZK_ENCRYPT_SERVICE_ID = IBinder.FIRST_CALL_TRANSACTION + 9
    const val TX_ZK_ENCRYPT_GROUP_BLOB = IBinder.FIRST_CALL_TRANSACTION + 10
    const val TX_ZK_DECRYPT_GROUP_BLOB = IBinder.FIRST_CALL_TRANSACTION + 11
    const val TX_ZK_DECRYPT_GROUP_UUID = IBinder.FIRST_CALL_TRANSACTION + 12
    const val TX_ZK_BUILD_GROUP_AUTH = IBinder.FIRST_CALL_TRANSACTION + 13
    const val TX_PARSE_SENDER_CERTIFICATE = IBinder.FIRST_CALL_TRANSACTION + 14
    const val TX_BUILD_DECRYPTION_ERROR_PLAINTEXT = IBinder.FIRST_CALL_TRANSACTION + 15
    const val TX_PARSE_PRE_KEY_MESSAGE_HEADER = IBinder.FIRST_CALL_TRANSACTION + 16
    const val TX_SESSION_HAS_SENDER_CHAIN = IBinder.FIRST_CALL_TRANSACTION + 17
    const val TX_SESSION_REMOTE_REGISTRATION_ID = IBinder.FIRST_CALL_TRANSACTION + 18
    const val TX_ARCHIVE_SESSION_RECORD = IBinder.FIRST_CALL_TRANSACTION + 19
    const val TX_BUILD_PRE_KEY_RECORD = IBinder.FIRST_CALL_TRANSACTION + 20
    const val TX_BUILD_SIGNED_PRE_KEY_RECORD = IBinder.FIRST_CALL_TRANSACTION + 21
    const val TX_SIGNED_PRE_KEY_RECORD_PUBLIC_KEY = IBinder.FIRST_CALL_TRANSACTION + 22
    const val TX_BUILD_KYBER_PRE_KEY_RECORD = IBinder.FIRST_CALL_TRANSACTION + 23

    const val TX_ENCRYPT_DM = IBinder.FIRST_CALL_TRANSACTION + 40
    const val TX_DECRYPT_DM = IBinder.FIRST_CALL_TRANSACTION + 41
    const val TX_PROCESS_PRE_KEY_BUNDLE = IBinder.FIRST_CALL_TRANSACTION + 42
    const val TX_CREATE_SENDER_KEY_DISTRIBUTION = IBinder.FIRST_CALL_TRANSACTION + 43
    const val TX_PROCESS_SENDER_KEY_DISTRIBUTION = IBinder.FIRST_CALL_TRANSACTION + 44
    const val TX_ENCRYPT_GROUP = IBinder.FIRST_CALL_TRANSACTION + 45
    const val TX_DECRYPT_GROUP = IBinder.FIRST_CALL_TRANSACTION + 46
    const val TX_SEALED_SENDER_ENCRYPT = IBinder.FIRST_CALL_TRANSACTION + 47
    const val TX_SEALED_SENDER_DECRYPT = IBinder.FIRST_CALL_TRANSACTION + 48

    const val STORE_TX_SAVE_IDENTITY = IBinder.FIRST_CALL_TRANSACTION + 0
    const val STORE_TX_IS_TRUSTED_IDENTITY = IBinder.FIRST_CALL_TRANSACTION + 1
    const val STORE_TX_GET_IDENTITY = IBinder.FIRST_CALL_TRANSACTION + 2
    const val STORE_TX_LOAD_SESSION = IBinder.FIRST_CALL_TRANSACTION + 3
    const val STORE_TX_LIST_SESSION_DEVICE_IDS = IBinder.FIRST_CALL_TRANSACTION + 4
    const val STORE_TX_STORE_SESSION = IBinder.FIRST_CALL_TRANSACTION + 5
    const val STORE_TX_CONTAINS_SESSION = IBinder.FIRST_CALL_TRANSACTION + 6
    const val STORE_TX_DELETE_SESSION = IBinder.FIRST_CALL_TRANSACTION + 7
    const val STORE_TX_DELETE_ALL_SESSIONS = IBinder.FIRST_CALL_TRANSACTION + 8
    const val STORE_TX_LOAD_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 9
    const val STORE_TX_STORE_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 10
    const val STORE_TX_CONTAINS_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 11
    const val STORE_TX_REMOVE_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 12
    const val STORE_TX_LOAD_SIGNED_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 13
    const val STORE_TX_LOAD_SIGNED_PRE_KEYS = IBinder.FIRST_CALL_TRANSACTION + 14
    const val STORE_TX_STORE_SIGNED_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 15
    const val STORE_TX_CONTAINS_SIGNED_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 16
    const val STORE_TX_REMOVE_SIGNED_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 17
    const val STORE_TX_LOAD_KYBER_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 18
    const val STORE_TX_LOAD_KYBER_PRE_KEYS = IBinder.FIRST_CALL_TRANSACTION + 19
    const val STORE_TX_STORE_KYBER_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 20
    const val STORE_TX_CONTAINS_KYBER_PRE_KEY = IBinder.FIRST_CALL_TRANSACTION + 21
    const val STORE_TX_MARK_KYBER_PRE_KEY_USED = IBinder.FIRST_CALL_TRANSACTION + 22
    const val STORE_TX_STORE_SENDER_KEY = IBinder.FIRST_CALL_TRANSACTION + 23
    const val STORE_TX_LOAD_SENDER_KEY = IBinder.FIRST_CALL_TRANSACTION + 24

    const val NET_TX_PING = IBinder.FIRST_CALL_TRANSACTION + 0
    const val NET_TX_CDSI_LOOKUP = IBinder.FIRST_CALL_TRANSACTION + 1

    /** True only on real Android ART (false on host JVM and Robolectric). */
    val isAndroidArtRuntime: Boolean by lazy {
        val vmName = System.getProperty("java.vm.name").orEmpty()
        val fingerprint = runCatching { Build.FINGERPRINT }.getOrDefault("")
        vmName.contains("Dalvik", ignoreCase = true) &&
            !fingerprint.equals("robolectric", ignoreCase = true)
    }

    fun Parcel.writeOptionalBytes(bytes: ByteArray?) {
        if (bytes == null) {
            writeInt(-1)
        } else {
            writeInt(bytes.size)
            writeByteArray(bytes)
        }
    }

    fun Parcel.readOptionalBytes(): ByteArray? {
        val len = readInt()
        if (len < 0) return null
        return createByteArray() ?: ByteArray(0)
    }

    fun Parcel.writeBytesList(items: List<ByteArray>) {
        writeInt(items.size)
        items.forEach { writeByteArray(it) }
    }

    fun Parcel.readBytesList(): List<ByteArray> {
        val count = readInt()
        return List(count) { createByteArray() ?: ByteArray(0) }
    }

    fun Parcel.writeStringList(items: Collection<String>) {
        writeInt(items.size)
        items.forEach { writeString(it) }
    }

    fun Parcel.readStringList(): List<String> {
        val count = readInt()
        return List(count) { readString().orEmpty() }
    }

    fun Parcel.writeProtocolIdentity(identity: ProtocolIdentity) {
        writeString(identity.ownAci)
        writeInt(identity.ownDeviceId)
        writeByteArray(identity.identityPublic)
        writeByteArray(identity.identityPrivate)
        writeInt(identity.registrationId)
    }

    fun Parcel.readProtocolIdentity(): ProtocolIdentity = ProtocolIdentity(
        ownAci = readString().orEmpty(),
        ownDeviceId = readInt(),
        identityPublic = createByteArray() ?: ByteArray(0),
        identityPrivate = createByteArray() ?: ByteArray(0),
        registrationId = readInt(),
    )

    fun Parcel.writePreKeyBundleInput(bundle: PreKeyBundleInput) {
        writeInt(bundle.registrationId)
        writeInt(bundle.preKeyId ?: -1)
        writeOptionalBytes(bundle.preKeyPublic)
        writeInt(bundle.signedPreKeyId)
        writeByteArray(bundle.signedPreKeyPublic)
        writeByteArray(bundle.signedPreKeySignature)
        writeByteArray(bundle.identityKey)
        writeInt(bundle.kyberPreKeyId)
        writeByteArray(bundle.kyberPreKeyPublic)
        writeByteArray(bundle.kyberPreKeySignature)
    }

    fun Parcel.readPreKeyBundleInput(): PreKeyBundleInput {
        val regId = readInt()
        val preKeyId = readInt().takeIf { it >= 0 }
        val preKeyPub = readOptionalBytes()
        val signedId = readInt()
        val signedPub = createByteArray() ?: ByteArray(0)
        val signedSig = createByteArray() ?: ByteArray(0)
        val idKey = createByteArray() ?: ByteArray(0)
        val kyberId = readInt()
        val kyberPub = createByteArray() ?: ByteArray(0)
        val kyberSig = createByteArray() ?: ByteArray(0)
        return PreKeyBundleInput(
            registrationId = regId,
            preKeyId = preKeyId,
            preKeyPublic = preKeyPub,
            signedPreKeyId = signedId,
            signedPreKeyPublic = signedPub,
            signedPreKeySignature = signedSig,
            identityKey = idKey,
            kyberPreKeyId = kyberId,
            kyberPreKeyPublic = kyberPub,
            kyberPreKeySignature = kyberSig,
        )
    }
}

/** Pure-bytes key pair returned across the isolated crypto boundary. */
data class KeyPairBytes(
    val publicKey: ByteArray,
    val privateKey: ByteArray,
)

/** Derived GroupsV2 secret params and 32-byte public group identifier. */
data class GroupParamsBytes(
    val secretParams: ByteArray,
    val groupIdentifier: ByteArray,
)

/** Parsed fields of a sealed-sender delivery certificate without retaining native handles. */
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

/** Pure-Kotlin exception signalling a replayed last-resort Kyber pre-key base key. */
class ReusedKyberBaseKeyException(message: String) : Exception(message)
