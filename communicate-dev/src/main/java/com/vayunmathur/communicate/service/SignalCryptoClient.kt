package com.vayunmathur.communicate.service

/**
 * In-process facade over pure-Rust `libcommunicate_signal_pq.so` ([SignalCryptoNative]) for
 * Signal protocol, GroupsV2 zkgroup, and sans-I/O CDSI SGX DCAP attestation operations.
 */
object SignalCryptoClient {

    /** Whether `libcommunicate_signal_pq.so` is loaded and available. */
    val isAvailable: Boolean
        get() = SignalCryptoNative.isAvailable

    // -- Key / signature / safety-number operations --

    fun generateIdentityKeyPair(): KeyPairBytes {
        val buf = SignalCryptoNative.unwrap(SignalCryptoNative.nativeGenerateIdentityKeyPair())
        return KeyPairBytes(SignalCryptoNative.readLenBytes(buf), SignalCryptoNative.readLenBytes(buf))
    }

    fun generateEcKeyPair(): KeyPairBytes {
        val buf = SignalCryptoNative.unwrap(SignalCryptoNative.nativeGenerateEcKeyPair())
        return KeyPairBytes(SignalCryptoNative.readLenBytes(buf), SignalCryptoNative.readLenBytes(buf))
    }

    fun ecSign(priv32: ByteArray, message: ByteArray): ByteArray =
        SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeEcSign(priv32, message))

    fun ecVerify(pubBytes: ByteArray, isRaw32: Boolean, message: ByteArray, sig64: ByteArray): Boolean {
        val bytes = SignalCryptoNative.unwrapBytes(
            SignalCryptoNative.nativeEcVerify(pubBytes, isRaw32, message, sig64),
        )
        return bytes.isNotEmpty() && bytes[0].toInt() != 0
    }

    fun ecRawPublicKeyBytes(serialized: ByteArray): ByteArray =
        SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeEcRawPublicKeyBytes(serialized))

    fun verifyAlternateIdentity(pniIdBytes: ByteArray, aciIdBytes: ByteArray, sig: ByteArray): Boolean {
        val bytes = SignalCryptoNative.unwrapBytes(
            SignalCryptoNative.nativeVerifyAlternateIdentity(pniIdBytes, aciIdBytes, sig),
        )
        return bytes.isNotEmpty() && bytes[0].toInt() != 0
    }

    fun signAlternateIdentity(pniPub33: ByteArray, pniPriv32: ByteArray, aciPub33: ByteArray): ByteArray =
        SignalCryptoNative.unwrapBytes(
            SignalCryptoNative.nativeSignAlternateIdentity(pniPub33, pniPriv32, aciPub33),
        )

    fun generateKyber1024KeyPair(): KeyPairBytes {
        val buf = SignalCryptoNative.unwrap(SignalCryptoNative.nativeGenerateKyber1024KeyPair())
        return KeyPairBytes(SignalCryptoNative.readLenBytes(buf), SignalCryptoNative.readLenBytes(buf))
    }

    fun computeSafetyNumber(
        localAci: String,
        localIdKey: ByteArray,
        remoteAci: String,
        remoteIdKey: ByteArray,
    ): String {
        val bytes = SignalCryptoNative.unwrapBytes(
            SignalCryptoNative.nativeComputeSafetyNumber(localAci, localIdKey, remoteAci, remoteIdKey),
        )
        return String(bytes, Charsets.UTF_8)
    }

    // -- Sans-I/O CDSI SGX attestation & Noise transport --

    fun cdsiEnclaveIdProdHex(): String =
        String(SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeCdsiEnclaveIdProdHex()), Charsets.UTF_8)

    fun cdsiHandshakeStart(attestationMsg: ByteArray, currentTimeSecs: Long): Pair<Long, ByteArray> {
        val buf = SignalCryptoNative.unwrap(
            SignalCryptoNative.nativeCdsiHandshakeStart(attestationMsg, currentTimeSecs),
        )
        return buf.long to SignalCryptoNative.readLenBytes(buf)
    }

    fun cdsiHandshakeFinish(handle: Long, serverResponse: ByteArray) {
        SignalCryptoNative.unwrap(SignalCryptoNative.nativeCdsiHandshakeFinish(handle, serverResponse))
    }

    fun cdsiEncryptRequest(
        handle: Long,
        previousE164s: Collection<String>,
        newE164s: Collection<String>,
        token: ByteArray?,
    ): ByteArray = SignalCryptoNative.unwrapBytes(
        SignalCryptoNative.nativeCdsiEncryptRequest(
            handle,
            SignalCryptoNative.encodeStringList(previousE164s),
            SignalCryptoNative.encodeStringList(newE164s),
            token,
        ),
    )

    fun cdsiEncryptTokenAck(handle: Long): ByteArray =
        SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeCdsiEncryptTokenAck(handle))

    fun cdsiDecryptResponse(handle: Long, encryptedFrame: ByteArray): ByteArray =
        SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeCdsiDecryptResponse(handle, encryptedFrame))

    fun cdsiParseResponses(frames: List<ByteArray>): CdsiParsedData {
        val buf = SignalCryptoNative.unwrap(
            SignalCryptoNative.nativeCdsiParseResponses(SignalCryptoNative.encodeBytesList(frames)),
        )
        val token = SignalCryptoNative.readLenBytes(buf)
        val permits = buf.int
        val count = buf.int
        val entries = List(count) {
            val e164 = String(SignalCryptoNative.readLenBytes(buf), Charsets.UTF_8)
            val aci = String(SignalCryptoNative.readLenBytes(buf), Charsets.UTF_8).ifEmpty { null }
            val pni = String(SignalCryptoNative.readLenBytes(buf), Charsets.UTF_8).ifEmpty { null }
            CdsiEntryData(e164 = e164, aci = aci, pni = pni)
        }
        return CdsiParsedData(token = token, debugPermitsUsed = permits, entries = entries)
    }

    fun cdsiClose(handle: Long) {
        if (isAvailable) SignalCryptoNative.nativeCdsiClose(handle)
    }
}
