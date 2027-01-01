package com.vayunmathur.communicate.service

/**
 * GroupsV2 (zkgroup), certificate, record, and test-fixture methods on [SignalCryptoClient]
 * (split for file length).
 */

fun SignalCryptoClient.deriveGroupSecretParams(masterKey32: ByteArray): GroupParamsBytes {
    val buf = SignalCryptoNative.unwrap(SignalCryptoNative.nativeDeriveGroupSecretParams(masterKey32))
    return GroupParamsBytes(
        secretParams = SignalCryptoNative.readLenBytes(buf),
        groupIdentifier = SignalCryptoNative.readLenBytes(buf),
    )
}

fun SignalCryptoClient.zkEncryptServiceId(secretParamsBytes: ByteArray, aci: String): ByteArray =
    SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeZkEncryptServiceId(secretParamsBytes, aci))

fun SignalCryptoClient.zkEncryptGroupBlob(secretParamsBytes: ByteArray, plaintext: ByteArray): ByteArray =
    SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeZkEncryptGroupBlob(secretParamsBytes, plaintext))

fun SignalCryptoClient.zkDecryptGroupBlob(secretParamsBytes: ByteArray, ciphertext: ByteArray): ByteArray =
    SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeZkDecryptGroupBlob(secretParamsBytes, ciphertext))

fun SignalCryptoClient.zkDecryptGroupUuid(secretParamsBytes: ByteArray, uuidCiphertext: ByteArray): String? {
    val bytes = SignalCryptoNative.unwrapBytes(
        SignalCryptoNative.nativeZkDecryptGroupUuid(secretParamsBytes, uuidCiphertext),
    )
    if (bytes.isEmpty() || bytes[0].toInt() == 0) return null
    return String(bytes, 1, bytes.size - 1, Charsets.UTF_8)
}

@Suppress("LongParameterList")
fun SignalCryptoClient.zkBuildGroupAuth(
    serverPublicParams: ByteArray,
    secretParamsBytes: ByteArray,
    aci: String,
    pni: String,
    redemptionTimeSeconds: Long,
    credentialBytes: ByteArray,
): String {
    val bytes = SignalCryptoNative.unwrapBytes(
        SignalCryptoNative.nativeZkBuildGroupAuth(
            serverPublicParams,
            secretParamsBytes,
            aci,
            pni,
            redemptionTimeSeconds,
            credentialBytes,
        ),
    )
    return String(bytes, Charsets.UTF_8)
}

fun SignalCryptoClient.parseSenderCertificate(certBytes: ByteArray): ParsedCertData {
    val buf = SignalCryptoNative.unwrap(SignalCryptoNative.nativeParseSenderCertificate(certBytes))
    val serialized = SignalCryptoNative.readLenBytes(buf)
    val expiration = buf.long
    val includesE164 = buf.get().toInt() != 0
    return ParsedCertData(serialized = serialized, expiration = expiration, includesE164 = includesE164)
}

fun SignalCryptoClient.buildDecryptionErrorPlaintext(
    originalContent: ByteArray,
    envelopeType: Int,
    timestamp: Long,
    senderDevice: Int,
): ByteArray = SignalCryptoNative.unwrapBytes(
    SignalCryptoNative.nativeBuildDecryptionErrorPlaintext(
        originalContent,
        envelopeType,
        timestamp,
        senderDevice,
    ),
)

fun SignalCryptoClient.parsePreKeyMessageHeader(ciphertext: ByteArray): PreKeyHeaderData {
    val buf = SignalCryptoNative.unwrap(SignalCryptoNative.nativeParsePreKeyMessageHeader(ciphertext))
    return PreKeyHeaderData(
        registrationId = buf.int,
        signedPreKeyId = buf.int,
        preKeyId = buf.int.takeIf { it >= 0 },
        identityKeySize = buf.int,
    )
}

fun SignalCryptoClient.sessionHasSenderChain(recordBytes: ByteArray): Boolean {
    if (recordBytes.isEmpty()) return false
    val bytes = SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeSessionHasSenderChain(recordBytes))
    return bytes.isNotEmpty() && bytes[0].toInt() != 0
}

fun SignalCryptoClient.sessionRemoteRegistrationId(recordBytes: ByteArray): Int =
    SignalCryptoNative.unwrap(SignalCryptoNative.nativeSessionRemoteRegistrationId(recordBytes)).int

fun SignalCryptoClient.archiveSessionRecord(recordBytes: ByteArray): ByteArray =
    SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeArchiveSessionRecord(recordBytes))

fun SignalCryptoClient.buildPreKeyRecord(id: Int, pub33: ByteArray, priv32: ByteArray): ByteArray =
    SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeBuildPreKeyRecord(id, pub33, priv32))

fun SignalCryptoClient.buildSignedPreKeyRecord(
    id: Int,
    timestamp: Long,
    pub33: ByteArray,
    priv32: ByteArray,
    signature: ByteArray,
): ByteArray = SignalCryptoNative.unwrapBytes(
    SignalCryptoNative.nativeBuildSignedPreKeyRecord(id, timestamp, pub33, priv32, signature),
)

fun SignalCryptoClient.signedPreKeyRecordPublicKey(recordBytes: ByteArray): ByteArray =
    SignalCryptoNative.unwrapBytes(SignalCryptoNative.nativeSignedPreKeyRecordPublicKey(recordBytes))

fun SignalCryptoClient.buildKyberPreKeyRecord(
    id: Int,
    timestamp: Long,
    pub1569: ByteArray,
    secret: ByteArray,
    signature: ByteArray,
): ByteArray = SignalCryptoNative.unwrapBytes(
    SignalCryptoNative.nativeBuildKyberPreKeyRecord(id, timestamp, pub1569, secret, signature),
)

// -- Test-fixture helpers (used by host unit tests) --

fun SignalCryptoClient.testGenerateServerSecretParams(): KeyPairBytes {
    val buf = SignalCryptoNative.unwrap(SignalCryptoNative.nativeTestGenerateServerSecretParams())
    return KeyPairBytes(SignalCryptoNative.readLenBytes(buf), SignalCryptoNative.readLenBytes(buf))
}

fun SignalCryptoClient.testIssueAuthCredentialWithPni(
    serverSecretParams: ByteArray,
    aci: String,
    pni: String,
    redemptionTimeSeconds: Long,
): ByteArray = SignalCryptoNative.unwrapBytes(
    SignalCryptoNative.nativeTestIssueAuthCredentialWithPni(
        serverSecretParams,
        aci,
        pni,
        redemptionTimeSeconds,
    ),
)

@Suppress("LongParameterList")
fun SignalCryptoClient.testCreateSenderCertificate(
    trustPriv32: ByteArray,
    keyId: Int,
    senderUuid: String,
    senderE164: String? = null,
    senderDeviceId: Int = 1,
    senderPub33: ByteArray,
    expirationMs: Long,
): ByteArray = SignalCryptoNative.unwrapBytes(
    SignalCryptoNative.nativeTestCreateSenderCertificate(
        trustPriv32,
        keyId,
        senderUuid,
        senderE164,
        senderDeviceId,
        senderPub33,
        expirationMs,
    ),
)

fun SignalCryptoClient.testValidateSenderCertificate(
    certBytes: ByteArray,
    trustRoots: List<ByteArray>,
    timestampMs: Long,
): Boolean {
    val bytes = SignalCryptoNative.unwrapBytes(
        SignalCryptoNative.nativeTestValidateSenderCertificate(
            certBytes,
            SignalCryptoNative.encodeBytesList(trustRoots),
            timestampMs,
        ),
    )
    return bytes.isNotEmpty() && bytes[0].toInt() != 0
}
