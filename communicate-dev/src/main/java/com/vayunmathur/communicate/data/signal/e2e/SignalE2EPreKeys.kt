package com.vayunmathur.communicate.data.signal.e2e

import com.vayunmathur.communicate.data.signal.e2e.SignalE2E.Companion.ONE_TIME_PREKEY_BATCH
import com.vayunmathur.communicate.data.signal.e2e.SignalE2E.Companion.ONE_TIME_PREKEY_FLOOR
import com.vayunmathur.communicate.data.signal.e2e.SignalE2E.Companion.b64
import com.vayunmathur.communicate.data.signal.e2e.SignalE2E.Companion.signSignedPreKey
import com.vayunmathur.communicate.data.signal.e2e.SignalE2E.PreKeyUpload
import com.vayunmathur.communicate.service.SignalCryptoClient
import com.vayunmathur.communicate.service.buildKyberPreKeyRecord
import com.vayunmathur.communicate.service.buildPreKeyRecord
import com.vayunmathur.communicate.service.buildSignedPreKeyRecord
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

private const val X25519_POINT_LEN = 32

/**
 * Pre-key lifecycle for [SignalE2E] (split for file length).
 * Routes all key generation, signing, verification, and record serialization through
 * [SignalCryptoClient] so `libsignal` never runs in the main process.
 */

internal suspend fun SignalE2E.ensureLocalPreKeysSuspend(): PreKeyUpload {
    val signed = ensureSignedPreKey()
    val kyber = ensureLastResortKyberPreKeySuspend()
    val oneTime = ensureOneTimePreKeysSuspend()
    return PreKeyUpload(signedPreKey = signed, lastResortKyber = kyber, oneTimeEcPreKeys = oneTime)
}

internal fun SignalE2E.ensureLocalPreKeys(): PreKeyUpload =
    runBlocking(Dispatchers.IO) { ensureLocalPreKeysSuspend() }

/**
 * Returns a payload when the signed pre-key had to be regenerated and needs registering, null when the
 * stored one was sound and simply seeded.
 */
internal fun SignalE2E.ensureSignedPreKey(): PreKeyUpload.KeyEntity? {
    val storedId = auth.signedPreKeyId
    if (storedId != 0 && rawStore.containsSignedPreKey(storedId)) return null
    if (storedId != 0 && seedStoredSignedPreKey(storedId)) return null
    return rotateSignedPreKey()
}

/** True when the stored material verified and was seeded into the store. */
internal fun SignalE2E.seedStoredSignedPreKey(id: Int): Boolean {
    val pub = b64(auth.signedPreKeyPublic)
    val priv = b64(auth.signedPreKeyPrivate)
    val signature = b64(auth.signedPreKeySignature)
    if (pub.isEmpty() || priv.isEmpty()) {
        Log.status(SignalE2E.TAG, "no stored signed pre-key material; rotating")
        return false
    }
    return try {
        val derivedPublic = RustSignalCrypto.publicFromPrivate(priv)
        if (derivedPublic == null) {
            Log.status(SignalE2E.TAG, "could not derive public half for signed pre-key $id; rotating")
            return false
        }
        // Compare the trailing 32B point bytes so 33B (0x05-prefixed) and 32B raw serializations align.
        if (!derivedPublic.takeLast(X25519_POINT_LEN).toByteArray()
                .contentEquals(pub.takeLast(X25519_POINT_LEN).toByteArray())) {
            Log.status(
                SignalE2E.TAG,
                "stored signed pre-key $id is inconsistent (private half derives a different public key); rotating",
            )
            return false
        }
        val identityOk = signature.isNotEmpty() &&
            SignalCryptoClient.ecVerify(
                pubBytes = ownIdentityPublicKeySerialized,
                isRaw32 = false,
                message = pub,
                sig64 = signature,
            )
        if (!identityOk) {
            Log.status(
                SignalE2E.TAG,
                "stored signed pre-key $id signature does not verify under our identity key; rotating",
            )
            return false
        }
        val record = SignalCryptoClient.buildSignedPreKeyRecord(id, System.currentTimeMillis(), pub, priv, signature)
        rawStore.storeSignedPreKey(id, record)
        Log.status(SignalE2E.TAG, "seeded signed pre-key $id into the protocol store")
        true
    } catch (expected: Throwable) {
        Log.status(SignalE2E.TAG, "could not rebuild signed pre-key $id; rotating", expected)
        false
    }
}

internal fun SignalE2E.rotateSignedPreKey(): PreKeyUpload.KeyEntity? = try {
    val keyPair = SignalCryptoClient.generateEcKeyPair()
    val publicKey = keyPair.publicKey
    val signature = signSignedPreKey(ownIdentityPrivate, publicKey)
    val id = auth.signedPreKeyId.takeIf { it != 0 }?.plus(1) ?: 1
    val record = SignalCryptoClient.buildSignedPreKeyRecord(
        id,
        System.currentTimeMillis(),
        publicKey,
        keyPair.privateKey,
        signature,
    )
    rawStore.storeSignedPreKey(id, record)
    Log.status(SignalE2E.TAG, "rotated signed pre-key to $id; needs registering")
    PreKeyUpload.KeyEntity(id, publicKey, signature)
} catch (expected: Throwable) {
    Log.error(SignalE2E.TAG, "could not rotate the signed pre-key", expected)
    null
}

internal suspend fun SignalE2E.ensureLastResortKyberPreKeySuspend(): PreKeyUpload.KeyEntity? {
    val existing = db.e2eKyberPreKeyDao().getAll()
    if (existing.any { it.lastResort }) return null
    return try {
        val keyPair = SignalCryptoClient.generateKyber1024KeyPair()
        val publicKey = keyPair.publicKey
        val signature = signSignedPreKey(ownIdentityPrivate, publicKey)
        val id = (existing.maxOfOrNull { it.id } ?: 0) + 1
        val record = SignalCryptoClient.buildKyberPreKeyRecord(
            id,
            System.currentTimeMillis(),
            publicKey,
            keyPair.privateKey,
            signature,
        )
        rawStore.storeKyberPreKey(id, record, lastResort = true)
        Log.status(SignalE2E.TAG, "generated last-resort Kyber pre-key $id; needs registering")
        PreKeyUpload.KeyEntity(id, publicKey, signature)
    } catch (expected: CancellationException) {
        throw expected
    } catch (expected: Throwable) {
        Log.status(SignalE2E.TAG, "could not generate a last-resort Kyber pre-key", expected)
        null
    }
}

internal suspend fun SignalE2E.ensureOneTimePreKeysSuspend(): List<PreKeyUpload.KeyEntity> {
    val have = db.e2ePreKeyDao().getAll().size
    if (have >= ONE_TIME_PREKEY_FLOOR) return emptyList()
    val maxId = db.e2ePreKeyDao().getMaxId()
    return (1..ONE_TIME_PREKEY_BATCH).mapNotNull { offset ->
        val id = maxId + offset
        try {
            val keyPair = SignalCryptoClient.generateEcKeyPair()
            val record = SignalCryptoClient.buildPreKeyRecord(id, keyPair.publicKey, keyPair.privateKey)
            rawStore.storePreKey(id, record)
            PreKeyUpload.KeyEntity(id, keyPair.publicKey)
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: Throwable) {
            Log.status(SignalE2E.TAG, "could not generate one-time pre-key $id", expected)
            null
        }
    }
}
