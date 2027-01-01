// PACKAGE STRUCTURE EXCEPTION (JNI)
package com.vayunmathur.communicate.service

import com.vayunmathur.library.log.NativeLoader
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Sole guarded JNI wrapper around `libcommunicate_signal_pq.so` (pure-Rust Signal protocol,
 * GroupsV2 zkgroup, and sans-I/O CDSI SGX DCAP attestation).
 */
internal object SignalCryptoNative {
    private const val TAG = "SignalCryptoNative"

    private const val STATUS_OK = 0
    private const val STATUS_UNTRUSTED_IDENTITY = 1
    private const val STATUS_INVALID_KEY_ID = 2
    private const val STATUS_NO_SESSION = 3
    private const val STATUS_REUSED_BASE_KEY = 4
    private const val STATUS_ILLEGAL_ARGUMENT = 5
    private const val STATUS_CDSI_INVALID_TOKEN = 7

    val isAvailable: Boolean = NativeLoader.load("communicate_signal_pq", TAG)

    private fun requireAvailable() {
        check(isAvailable) { "libcommunicate_signal_pq.so failed to load" }
    }

    /** Decode `[status_u8, payload...]` or throw the matching typed exception. */
    fun unwrap(framed: ByteArray?): ByteBuffer {
        requireAvailable()
        val bytes = framed ?: error("native communicate_signal_pq call returned null")
        if (bytes.isEmpty()) error("native communicate_signal_pq call returned empty frame")
        val status = bytes[0].toInt() and 0xFF
        if (status == STATUS_OK) {
            return ByteBuffer.wrap(bytes, 1, bytes.size - 1)
        }
        val detail = String(bytes, 1, bytes.size - 1, Charsets.UTF_8)
        throw when (status) {
            STATUS_UNTRUSTED_IDENTITY -> UntrustedIdentityException(detail)
            STATUS_INVALID_KEY_ID -> InvalidKeyIdException(detail)
            STATUS_NO_SESSION -> NoSessionException(detail)
            STATUS_REUSED_BASE_KEY -> ReusedBaseKeyException(detail)
            STATUS_ILLEGAL_ARGUMENT -> IllegalArgumentException(detail)
            STATUS_CDSI_INVALID_TOKEN -> CdsiInvalidTokenException(detail)
            else -> IllegalStateException(detail.ifEmpty { "signal crypto error $status" })
        }
    }

    fun unwrapBytes(framed: ByteArray?): ByteArray {
        val buf = unwrap(framed)
        val out = ByteArray(buf.remaining())
        buf.get(out)
        return out
    }

    fun readLenBytes(buf: ByteBuffer): ByteArray {
        val len = buf.int
        require(len >= 0 && len <= buf.remaining()) { "invalid length prefix $len" }
        val out = ByteArray(len)
        buf.get(out)
        return out
    }

    fun encodeBytesList(items: Collection<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        val lenBuf = ByteArray(Int.SIZE_BYTES)
        for (item in items) {
            ByteBuffer.wrap(lenBuf).putInt(item.size)
            out.write(lenBuf)
            out.write(item)
        }
        return out.toByteArray()
    }

    fun encodeStringList(items: Collection<String>): ByteArray =
        encodeBytesList(items.map { it.toByteArray(Charsets.UTF_8) })

    // -- Pure crypto / key / safety-number / zkgroup ops --

    @JvmStatic external fun nativeGenerateIdentityKeyPair(): ByteArray?
    @JvmStatic external fun nativeGenerateEcKeyPair(): ByteArray?
    @JvmStatic external fun nativeEcSign(priv32: ByteArray, message: ByteArray): ByteArray?
    @JvmStatic external fun nativeEcVerify(
        pubBytes: ByteArray,
        isRaw32: Boolean,
        message: ByteArray,
        sig64: ByteArray,
    ): ByteArray?
    @JvmStatic external fun nativeEcRawPublicKeyBytes(serialized: ByteArray): ByteArray?
    @JvmStatic external fun nativeVerifyAlternateIdentity(
        pniIdBytes: ByteArray,
        aciIdBytes: ByteArray,
        sig: ByteArray,
    ): ByteArray?
    @JvmStatic external fun nativeSignAlternateIdentity(
        pniPub: ByteArray,
        pniPriv: ByteArray,
        aciPub: ByteArray,
    ): ByteArray?
    @JvmStatic external fun nativeGenerateKyber1024KeyPair(): ByteArray?
    @JvmStatic external fun nativeComputeSafetyNumber(
        localAci: String,
        localId: ByteArray,
        remoteAci: String,
        remoteId: ByteArray,
    ): ByteArray?
    @JvmStatic external fun nativeDeriveGroupSecretParams(masterKey32: ByteArray): ByteArray?
    @JvmStatic external fun nativeZkEncryptServiceId(secretParams: ByteArray, aci: String): ByteArray?
    @JvmStatic external fun nativeZkEncryptGroupBlob(secretParams: ByteArray, plaintext: ByteArray): ByteArray?
    @JvmStatic external fun nativeZkDecryptGroupBlob(secretParams: ByteArray, ciphertext: ByteArray): ByteArray?
    @JvmStatic external fun nativeZkDecryptGroupUuid(secretParams: ByteArray, uuidCt: ByteArray): ByteArray?
    @JvmStatic external fun nativeZkBuildGroupAuth(
        serverPub: ByteArray,
        secretParams: ByteArray,
        aci: String,
        pni: String,
        redemptionTimeSeconds: Long,
        credential: ByteArray,
    ): ByteArray?

    // -- Certs / records / test-fixture helpers --

    @JvmStatic external fun nativeParseSenderCertificate(certBytes: ByteArray): ByteArray?
    @JvmStatic external fun nativeBuildDecryptionErrorPlaintext(
        originalContent: ByteArray,
        envelopeType: Int,
        timestampMs: Long,
        senderDevice: Int,
    ): ByteArray?
    @JvmStatic external fun nativeParsePreKeyMessageHeader(ciphertext: ByteArray): ByteArray?
    @JvmStatic external fun nativeSessionHasSenderChain(record: ByteArray): ByteArray?
    @JvmStatic external fun nativeSessionRemoteRegistrationId(record: ByteArray): ByteArray?
    @JvmStatic external fun nativeArchiveSessionRecord(record: ByteArray): ByteArray?
    @JvmStatic external fun nativeBuildPreKeyRecord(id: Int, pub33: ByteArray, priv32: ByteArray): ByteArray?
    @JvmStatic external fun nativeBuildSignedPreKeyRecord(
        id: Int,
        timestampMs: Long,
        pub33: ByteArray,
        priv32: ByteArray,
        sig: ByteArray,
    ): ByteArray?
    @JvmStatic external fun nativeSignedPreKeyRecordPublicKey(record: ByteArray): ByteArray?
    @JvmStatic external fun nativeBuildKyberPreKeyRecord(
        id: Int,
        timestampMs: Long,
        pub1569: ByteArray,
        secret: ByteArray,
        sig: ByteArray,
    ): ByteArray?
    @JvmStatic external fun nativeTestGenerateServerSecretParams(): ByteArray?
    @JvmStatic external fun nativeTestIssueAuthCredentialWithPni(
        serverSecret: ByteArray,
        aci: String,
        pni: String,
        redemptionTimeSeconds: Long,
    ): ByteArray?
    @JvmStatic external fun nativeTestCreateSenderCertificate(
        trustPriv32: ByteArray,
        keyId: Int,
        senderUuid: String,
        senderE164: String?,
        senderDeviceId: Int,
        senderPub33: ByteArray,
        expirationMs: Long,
    ): ByteArray?
    @JvmStatic external fun nativeTestValidateSenderCertificate(
        certBytes: ByteArray,
        trustRootsEncoded: ByteArray,
        timestampMs: Long,
    ): ByteArray?

    // -- Stateful Signal protocol ops --

    @Suppress("LongParameterList")
    @JvmStatic external fun nativeEncryptDM(
        ownAci: String,
        ownDeviceId: Int,
        idPub: ByteArray,
        idPriv: ByteArray,
        regId: Int,
        storeCb: SignalStoreCallback,
        recipientAci: String,
        recipientDeviceId: Int,
        paddedPlaintext: ByteArray,
    ): ByteArray?

    @Suppress("LongParameterList")
    @JvmStatic external fun nativeDecryptDM(
        ownAci: String,
        ownDeviceId: Int,
        idPub: ByteArray,
        idPriv: ByteArray,
        regId: Int,
        storeCb: SignalStoreCallback,
        senderAci: String,
        senderDeviceId: Int,
        isPreKey: Boolean,
        ciphertext: ByteArray,
    ): ByteArray?

    @Suppress("LongParameterList")
    @JvmStatic external fun nativeProcessPreKeyBundle(
        ownAci: String,
        ownDeviceId: Int,
        idPub: ByteArray,
        idPriv: ByteArray,
        regId: Int,
        storeCb: SignalStoreCallback,
        recipientAci: String,
        recipientDeviceId: Int,
        bundleRegId: Int,
        preKeyId: Int,
        preKeyPub: ByteArray?,
        signedPreKeyId: Int,
        signedPreKeyPub: ByteArray,
        signedPreKeySig: ByteArray,
        peerIdentityKey: ByteArray,
        kyberPreKeyId: Int,
        kyberPreKeyPub: ByteArray,
        kyberPreKeySig: ByteArray,
    ): ByteArray?

    @Suppress("LongParameterList")
    @JvmStatic external fun nativeCreateSenderKeyDistribution(
        ownAci: String,
        ownDeviceId: Int,
        idPub: ByteArray,
        idPriv: ByteArray,
        regId: Int,
        storeCb: SignalStoreCallback,
        distributionId: String,
    ): ByteArray?

    @Suppress("LongParameterList")
    @JvmStatic external fun nativeProcessSenderKeyDistribution(
        idPub: ByteArray,
        idPriv: ByteArray,
        regId: Int,
        storeCb: SignalStoreCallback,
        senderAci: String,
        senderDeviceId: Int,
        skdmBytes: ByteArray,
    ): ByteArray?

    @Suppress("LongParameterList")
    @JvmStatic external fun nativeEncryptGroup(
        ownAci: String,
        ownDeviceId: Int,
        idPub: ByteArray,
        idPriv: ByteArray,
        regId: Int,
        storeCb: SignalStoreCallback,
        distributionId: String,
        paddedPlaintext: ByteArray,
    ): ByteArray?

    @Suppress("LongParameterList")
    @JvmStatic external fun nativeDecryptGroup(
        idPub: ByteArray,
        idPriv: ByteArray,
        regId: Int,
        storeCb: SignalStoreCallback,
        senderAci: String,
        senderDeviceId: Int,
        ciphertext: ByteArray,
    ): ByteArray?

    @Suppress("LongParameterList")
    @JvmStatic external fun nativeSealedSenderEncrypt(
        idPub: ByteArray,
        idPriv: ByteArray,
        regId: Int,
        storeCb: SignalStoreCallback,
        recipientAci: String,
        recipientDeviceId: Int,
        paddedPlaintext: ByteArray,
        senderCertBytes: ByteArray,
    ): ByteArray?

    @Suppress("LongParameterList")
    @JvmStatic external fun nativeSealedSenderDecrypt(
        ownAci: String,
        ownDeviceId: Int,
        idPub: ByteArray,
        idPriv: ByteArray,
        regId: Int,
        storeCb: SignalStoreCallback,
        ciphertext: ByteArray,
        trustRootsEncoded: ByteArray,
        timestampMs: Long,
    ): ByteArray?

    // -- Sans-I/O CDSI SGX attestation & Noise transport --

    @JvmStatic external fun nativeCdsiEnclaveIdProdHex(): ByteArray?
    @JvmStatic external fun nativeCdsiHandshakeStart(
        attestationMsg: ByteArray,
        currentTimeSecs: Long,
    ): ByteArray?
    @JvmStatic external fun nativeCdsiHandshakeFinish(handle: Long, serverResponse: ByteArray): ByteArray?
    @JvmStatic external fun nativeCdsiEncryptRequest(
        handle: Long,
        prevE164sEncoded: ByteArray,
        newE164sEncoded: ByteArray,
        token: ByteArray?,
    ): ByteArray?
    @JvmStatic external fun nativeCdsiEncryptTokenAck(handle: Long): ByteArray?
    @JvmStatic external fun nativeCdsiDecryptResponse(handle: Long, encryptedFrame: ByteArray): ByteArray?
    @JvmStatic external fun nativeCdsiParseResponses(framesEncoded: ByteArray): ByteArray?
    @JvmStatic external fun nativeCdsiClose(handle: Long)
}
