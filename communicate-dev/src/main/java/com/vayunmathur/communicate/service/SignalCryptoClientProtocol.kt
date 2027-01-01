package com.vayunmathur.communicate.service

/**
 * Stateful Signal protocol operations on [SignalCryptoClient] (split for file length).
 */

private fun decodeEncrypted(framed: ByteArray?): EncryptedMessageData {
    val buf = SignalCryptoNative.unwrap(framed)
    return EncryptedMessageData(
        ciphertextType = buf.int,
        remoteRegistrationId = buf.int,
        data = SignalCryptoNative.readLenBytes(buf),
    )
}

fun SignalCryptoClient.encryptDM(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    recipientAci: String,
    recipientDeviceId: Int,
    paddedPlaintext: ByteArray,
): EncryptedMessageData = decodeEncrypted(
    SignalCryptoNative.nativeEncryptDM(
        ownAci = identity.ownAci,
        ownDeviceId = identity.ownDeviceId,
        idPub = identity.identityPublic,
        idPriv = identity.identityPrivate,
        regId = identity.registrationId,
        storeCb = SignalStoreCallback(store),
        recipientAci = recipientAci,
        recipientDeviceId = recipientDeviceId,
        paddedPlaintext = paddedPlaintext,
    ),
)

@Suppress("LongParameterList")
fun SignalCryptoClient.decryptDM(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    senderAci: String,
    senderDeviceId: Int,
    isPreKey: Boolean,
    ciphertext: ByteArray,
): ByteArray = SignalCryptoNative.unwrapBytes(
    SignalCryptoNative.nativeDecryptDM(
        ownAci = identity.ownAci,
        ownDeviceId = identity.ownDeviceId,
        idPub = identity.identityPublic,
        idPriv = identity.identityPrivate,
        regId = identity.registrationId,
        storeCb = SignalStoreCallback(store),
        senderAci = senderAci,
        senderDeviceId = senderDeviceId,
        isPreKey = isPreKey,
        ciphertext = ciphertext,
    ),
)

fun SignalCryptoClient.processPreKeyBundle(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    recipientAci: String,
    recipientDeviceId: Int,
    bundle: PreKeyBundleInput,
) {
    SignalCryptoNative.unwrap(
        SignalCryptoNative.nativeProcessPreKeyBundle(
            ownAci = identity.ownAci,
            ownDeviceId = identity.ownDeviceId,
            idPub = identity.identityPublic,
            idPriv = identity.identityPrivate,
            regId = identity.registrationId,
            storeCb = SignalStoreCallback(store),
            recipientAci = recipientAci,
            recipientDeviceId = recipientDeviceId,
            bundleRegId = bundle.registrationId,
            preKeyId = bundle.preKeyId ?: -1,
            preKeyPub = bundle.preKeyPublic,
            signedPreKeyId = bundle.signedPreKeyId,
            signedPreKeyPub = bundle.signedPreKeyPublic,
            signedPreKeySig = bundle.signedPreKeySignature,
            peerIdentityKey = bundle.identityKey,
            kyberPreKeyId = bundle.kyberPreKeyId,
            kyberPreKeyPub = bundle.kyberPreKeyPublic,
            kyberPreKeySig = bundle.kyberPreKeySignature,
        ),
    )
}

fun SignalCryptoClient.createSenderKeyDistribution(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    distributionId: String,
): ByteArray = SignalCryptoNative.unwrapBytes(
    SignalCryptoNative.nativeCreateSenderKeyDistribution(
        ownAci = identity.ownAci,
        ownDeviceId = identity.ownDeviceId,
        idPub = identity.identityPublic,
        idPriv = identity.identityPrivate,
        regId = identity.registrationId,
        storeCb = SignalStoreCallback(store),
        distributionId = distributionId,
    ),
)

fun SignalCryptoClient.processSenderKeyDistribution(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    senderAci: String,
    senderDeviceId: Int,
    skdmBytes: ByteArray,
) {
    SignalCryptoNative.unwrap(
        SignalCryptoNative.nativeProcessSenderKeyDistribution(
            idPub = identity.identityPublic,
            idPriv = identity.identityPrivate,
            regId = identity.registrationId,
            storeCb = SignalStoreCallback(store),
            senderAci = senderAci,
            senderDeviceId = senderDeviceId,
            skdmBytes = skdmBytes,
        ),
    )
}

fun SignalCryptoClient.encryptGroup(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    distributionId: String,
    paddedPlaintext: ByteArray,
): EncryptedMessageData = decodeEncrypted(
    SignalCryptoNative.nativeEncryptGroup(
        ownAci = identity.ownAci,
        ownDeviceId = identity.ownDeviceId,
        idPub = identity.identityPublic,
        idPriv = identity.identityPrivate,
        regId = identity.registrationId,
        storeCb = SignalStoreCallback(store),
        distributionId = distributionId,
        paddedPlaintext = paddedPlaintext,
    ),
)

fun SignalCryptoClient.decryptGroup(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    senderAci: String,
    senderDeviceId: Int,
    ciphertext: ByteArray,
): ByteArray = SignalCryptoNative.unwrapBytes(
    SignalCryptoNative.nativeDecryptGroup(
        idPub = identity.identityPublic,
        idPriv = identity.identityPrivate,
        regId = identity.registrationId,
        storeCb = SignalStoreCallback(store),
        senderAci = senderAci,
        senderDeviceId = senderDeviceId,
        ciphertext = ciphertext,
    ),
)

@Suppress("LongParameterList")
fun SignalCryptoClient.sealedSenderEncrypt(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    recipientAci: String,
    recipientDeviceId: Int,
    paddedPlaintext: ByteArray,
    senderCertBytes: ByteArray,
): EncryptedMessageData = decodeEncrypted(
    SignalCryptoNative.nativeSealedSenderEncrypt(
        idPub = identity.identityPublic,
        idPriv = identity.identityPrivate,
        regId = identity.registrationId,
        storeCb = SignalStoreCallback(store),
        recipientAci = recipientAci,
        recipientDeviceId = recipientDeviceId,
        paddedPlaintext = paddedPlaintext,
        senderCertBytes = senderCertBytes,
    ),
)

fun SignalCryptoClient.sealedSenderDecrypt(
    identity: ProtocolIdentity,
    store: RawProtocolStore,
    ciphertext: ByteArray,
    trustRoots: List<ByteArray>,
    timestampMs: Long,
): SealedDecryptData {
    val buf = SignalCryptoNative.unwrap(
        SignalCryptoNative.nativeSealedSenderDecrypt(
            ownAci = identity.ownAci,
            ownDeviceId = identity.ownDeviceId,
            idPub = identity.identityPublic,
            idPriv = identity.identityPrivate,
            regId = identity.registrationId,
            storeCb = SignalStoreCallback(store),
            ciphertext = ciphertext,
            trustRootsEncoded = SignalCryptoNative.encodeBytesList(trustRoots),
            timestampMs = timestampMs,
        ),
    )
    val padded = SignalCryptoNative.readLenBytes(buf)
    val senderUuid = String(SignalCryptoNative.readLenBytes(buf), Charsets.UTF_8)
    val deviceId = buf.int
    return SealedDecryptData(paddedMessage = padded, senderUuid = senderUuid, senderDeviceId = deviceId)
}
