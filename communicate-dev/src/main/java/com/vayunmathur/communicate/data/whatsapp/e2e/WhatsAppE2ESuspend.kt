package com.vayunmathur.communicate.data.whatsapp.e2e

import com.vayunmathur.communicate.data.whatsapp.WhatsAppE2EPreKey
import com.vayunmathur.communicate.data.whatsapp.WhatsAppE2ESenderKey
import com.vayunmathur.communicate.data.whatsapp.WhatsAppE2ESession
import com.vayunmathur.communicate.data.whatsapp.WhatsAppProtocol
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

/**
 * Non-blocking `suspend` Room-backed E2E operations for [WhatsAppE2E] (split for file length and
 * to keep production coroutine callers off `runBlocking`). Serialized via [WhatsAppE2E.storeMutex].
 */

suspend fun WhatsAppE2E.hasSessionSuspend(jid: String): Boolean {
    val (name, dev) = parseJid(jid)
    return db.e2eSessionDao().exists(name, dev)
}

suspend fun WhatsAppE2E.deleteSessionSuspend(jid: String) =
    storeMutex.withLock {
        val (name, dev) = parseJid(jid)
        db.e2eSessionDao().delete(name, dev)
    }

suspend fun WhatsAppE2E.encryptDMSuspend(
    jid: String,
    paddedPlaintext: ByteArray,
): WhatsAppE2E.EncResult =
    storeMutex.withLock {
        val (name, dev) = parseJid(jid)
        val entity =
            db.e2eSessionDao().get(name, dev)
                ?: throw IllegalStateException("No session for $jid")
        val result = RustWhatsAppCrypto.encryptSplit(entity.record, paddedPlaintext)
        db.e2eSessionDao().insert(WhatsAppE2ESession(name, dev, result.newSession))
        WhatsAppE2E.EncResult(if (result.isPreKey) "pkmsg" else "msg", result.body)
    }

suspend fun WhatsAppE2E.decryptDMSuspend(
    jid: String,
    isPreKey: Boolean,
    ciphertext: ByteArray,
): ByteArray =
    storeMutex.withLock {
        val (name, dev) = parseJid(jid)
        if (isPreKey) {
            decryptPreKeyMessageSuspend(name, dev, ciphertext)
        } else {
            val entity =
                db.e2eSessionDao().get(name, dev)
                    ?: throw IllegalStateException("No session for $jid (msg)")
            val decrypted = RustWhatsAppCrypto.decryptMessageSplit(entity.record, ciphertext)
            db.e2eSessionDao().insert(WhatsAppE2ESession(name, dev, decrypted.newSession))
            decrypted.plaintext
        }
    }

private suspend fun WhatsAppE2E.decryptPreKeyMessageSuspend(
    name: String,
    dev: Int,
    ciphertext: ByteArray,
): ByteArray {
    val preKeyId = WhatsAppE2E.parsePreKeyIdFromMessage(ciphertext)
    val oneTimePriv: ByteArray? =
        if (preKeyId != null) {
            val entity = db.e2ePreKeyDao().get(preKeyId)
            entity?.let { rec ->
                if (rec.record.size >= WhatsAppE2E.IDENTITY_KEY_SIZE) {
                    rec.record.copyOfRange(0, WhatsAppE2E.IDENTITY_KEY_SIZE)
                } else {
                    null
                }
            }
        } else {
            null
        }
    val decrypted =
        RustWhatsAppCrypto.decryptPreKeySplit(
            localIdentityPrivate = ownIdentityPrivate,
            localIdentityPublic = ownIdentityPublicKey,
            signedPreKeyPrivate = ownSignedPreKeyPrivate,
            oneTimePrivate = oneTimePriv,
            preKeyMessageBytes = ciphertext,
        )
    db.e2eSessionDao().insert(WhatsAppE2ESession(name, dev, decrypted.newSession))
    if (preKeyId != null) {
        try {
            db.e2ePreKeyDao().delete(preKeyId)
        } catch (expected: CancellationException) {
            throw expected
        } catch (expected: Exception) {
            Log.status(WhatsAppE2E.TAG, "Failed to delete consumed prekey $preKeyId", expected)
        }
    }
    return decrypted.plaintext
}

suspend fun WhatsAppE2E.processPreKeyBundleSuspend(
    jid: String,
    bundle: WhatsAppE2E.ParsedPreKeyBundle,
) = storeMutex.withLock {
    val (name, dev) = parseJid(jid)
    val sessionBytes =
        RustWhatsAppCrypto.processPreKeyBundle(
            localIdentityPrivate = ownIdentityPrivate,
            localIdentityPublic = ownIdentityPublicKey,
            localRegistrationId = auth.registrationId,
            registrationId = bundle.registrationId,
            preKeyId = bundle.preKeyId ?: -1,
            preKeyPublic = bundle.preKeyPublic,
            signedPreKeyId = bundle.signedPreKeyId,
            signedPreKeyPublic = bundle.signedPreKeyPublic,
            signedPreKeySignature = bundle.signedPreKeySignature,
            identityKey = bundle.identityKey,
        ) ?: throw IllegalStateException("Rust processPreKeyBundle returned null")
    db.e2eSessionDao().insert(WhatsAppE2ESession(name, dev, sessionBytes))
}

suspend fun WhatsAppE2E.createSenderKeyDistributionSuspend(groupJid: String): ByteArray =
    storeMutex.withLock {
        val created = RustWhatsAppCrypto.createSenderKeySplit()
        db.e2eSenderKeyDao().insert(
            WhatsAppE2ESenderKey(ownUser, ownDeviceId, groupJid, created.state),
        )
        created.skdm
    }

suspend fun WhatsAppE2E.encryptGroupWithDistributionSuspend(
    groupJid: String,
    paddedPlaintext: ByteArray,
): Pair<ByteArray, ByteArray> =
    storeMutex.withLock {
        val created = RustWhatsAppCrypto.createSenderKeySplit()
        val encrypted = RustWhatsAppCrypto.encryptGroupSplit(created.state, paddedPlaintext)
        db.e2eSenderKeyDao().insert(
            WhatsAppE2ESenderKey(ownUser, ownDeviceId, groupJid, encrypted.newState),
        )
        created.skdm to encrypted.data
    }

suspend fun WhatsAppE2E.processSenderKeyDistributionSuspend(
    groupJid: String,
    senderJid: String,
    skdmBytes: ByteArray,
) = storeMutex.withLock {
    val (sName, sDev) = parseJid(senderJid)
    val stateBytes =
        RustWhatsAppCrypto.processSenderKey(skdmBytes)
            ?: throw IllegalStateException("processSenderKey returned null")
    db.e2eSenderKeyDao().insert(
        WhatsAppE2ESenderKey(sName, sDev, groupJid, stateBytes),
    )
}

suspend fun WhatsAppE2E.encryptGroupSuspend(
    groupJid: String,
    paddedPlaintext: ByteArray,
): ByteArray =
    storeMutex.withLock {
        var stateEntity = db.e2eSenderKeyDao().get(ownUser, ownDeviceId, groupJid)
        if (stateEntity == null) {
            val created = RustWhatsAppCrypto.createSenderKeySplit()
            val newEntity = WhatsAppE2ESenderKey(ownUser, ownDeviceId, groupJid, created.state)
            db.e2eSenderKeyDao().insert(newEntity)
            stateEntity = newEntity
        }
        val encrypted = RustWhatsAppCrypto.encryptGroupSplit(stateEntity.record, paddedPlaintext)
        db.e2eSenderKeyDao().insert(
            WhatsAppE2ESenderKey(ownUser, ownDeviceId, groupJid, encrypted.newState),
        )
        encrypted.data
    }

suspend fun WhatsAppE2E.decryptGroupSuspend(
    groupJid: String,
    senderJid: String,
    ciphertext: ByteArray,
): ByteArray =
    storeMutex.withLock {
        val (sName, sDev) = parseJid(senderJid)
        val entity =
            db.e2eSenderKeyDao().get(sName, sDev, groupJid)
                ?: throw IllegalStateException("No sender key for $senderJid in $groupJid")
        val decrypted = RustWhatsAppCrypto.decryptGroupSplit(entity.record, ciphertext)
        db.e2eSenderKeyDao().insert(
            WhatsAppE2ESenderKey(sName, sDev, groupJid, decrypted.newState),
        )
        decrypted.data
    }

private data class LocalWaPreKey(
    val id: Int,
    val publicKey: ByteArray,
)

private suspend fun WhatsAppE2E.generatePreKeysSuspend(count: Int): List<LocalWaPreKey> =
    storeMutex.withLock {
        val maxId = db.e2ePreKeyDao().getMaxId()
        val entities = ArrayList<WhatsAppE2EPreKey>(count)
        val locals = ArrayList<LocalWaPreKey>(count)
        for (i in 1..count) {
            val id = maxId + i
            val kp = RustWhatsAppCrypto.generateKeyPairSplit()
            val record = kp.privateKey + kp.publicKey
            entities.add(WhatsAppE2EPreKey(id, record, uploaded = false))
            locals.add(LocalWaPreKey(id, kp.publicKey))
        }
        db.e2ePreKeyDao().insertAll(entities)
        locals
    }

suspend fun WhatsAppE2E.buildPreKeyUploadContentSuspend(initialUpload: Boolean): List<WhatsAppProtocol.Node> {
    val wanted = if (initialUpload) WhatsAppE2E.INITIAL_PREKEY_UPLOAD else WhatsAppE2E.REFILL_PREKEY_COUNT
    val records = generatePreKeysSuspend(wanted)

    val regBytes = ByteArray(WhatsAppE2E.REGISTRATION_ID_SIZE)
    regBytes[0] = (auth.registrationId ushr WhatsAppE2E.SHIFT_BYTE3).toByte()
    regBytes[1] = (auth.registrationId ushr WhatsAppE2E.SHIFT_BYTE2).toByte()
    regBytes[2] = (auth.registrationId ushr WhatsAppE2E.SHIFT_BYTE1).toByte()
    regBytes[WhatsAppE2E.REGISTRATION_ID_SIZE - 1] = auth.registrationId.toByte()

    val listNode =
        WhatsAppProtocol.Node(
            tag = "list",
            content = records.map { preKeyToNode(it.id, it.publicKey, null) },
        )
    val signedNode =
        preKeyToNode(
            auth.signedPreKeyId,
            WhatsAppE2E.b64(auth.signedPreKeyPublic),
            WhatsAppE2E.b64(auth.signedPreKeySignature),
        )

    return listOf(
        WhatsAppProtocol.Node(tag = "registration", data = regBytes),
        WhatsAppProtocol.Node(tag = "type", data = byteArrayOf(WhatsAppE2E.PREKEY_VERSION_BYTE)),
        WhatsAppProtocol.Node(tag = "identity", data = ownIdentityPublicKey),
        listNode,
        signedNode,
    )
}

suspend fun WhatsAppE2E.markPreKeysUploadedSuspend() =
    storeMutex.withLock {
        val maxId = db.e2ePreKeyDao().getMaxId()
        db.e2ePreKeyDao().markUploadedUpTo(maxId)
    }

suspend fun WhatsAppE2E.buildRetryReceiptKeysNodeSuspend(accountDeviceIdentity: ByteArray?): WhatsAppProtocol.Node {
    val oneTime = generatePreKeysSuspend(1).first()
    val children =
        mutableListOf(
            WhatsAppProtocol.Node(tag = "type", data = byteArrayOf(WhatsAppE2E.PREKEY_VERSION_BYTE)),
            WhatsAppProtocol.Node(tag = "identity", data = ownIdentityPublicKey),
            preKeyToNode(oneTime.id, oneTime.publicKey, null),
            preKeyToNode(
                auth.signedPreKeyId,
                WhatsAppE2E.b64(auth.signedPreKeyPublic),
                WhatsAppE2E.b64(auth.signedPreKeySignature),
            ),
        )
    if (accountDeviceIdentity != null) {
        children.add(WhatsAppProtocol.Node(tag = "device-identity", data = accountDeviceIdentity))
    }
    return WhatsAppProtocol.Node(tag = "keys", content = children)
}
