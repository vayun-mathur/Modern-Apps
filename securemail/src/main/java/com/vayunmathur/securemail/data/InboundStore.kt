package com.vayunmathur.securemail.data

import android.content.Context
import android.util.Base64
import com.vayunmathur.library.log.Log
import com.vayunmathur.securemail.domain.mail.AddressValidator
import com.vayunmathur.securemail.domain.mail.MimeCodec
import com.vayunmathur.securemail.domain.pgp.PgpCrypto
import com.vayunmathur.securemail.network.MailSocket
import com.vayunmathur.securemail.platform.crypto.KeyManager
import kotlinx.coroutines.CancellationException

/**
 * Single choke point for inbound socket frames (relay MSG + SMTP-ingested
 * blobs): writes to the Room vault, decrypting immediately when the Keystore
 * holds the S2K passphrase. Used by both [MailSocketService] (live socket)
 * and [MailSyncWorker] (background drain) so arrival behavior is identical
 * everywhere — no caller duplicates this logic.
 */
object InboundStore {
    private const val TAG = "InboundStore"

    private suspend fun verifyInboundSender(
        senderAddr: String,
        pgpBytes: ByteArray,
        secretArmor: String,
        passphrase: String,
        provisional: String,
        senderKeyResolver: suspend (String) -> String?,
    ): Pair<String, String?> {
        if (senderAddr.isEmpty()) return provisional to null
        val senderKey = senderKeyResolver(senderAddr) ?: return provisional to null
        return runCatching {
            val checked = PgpCrypto.decryptVerify(pgpBytes, secretArmor, passphrase, senderKey)
            checked.payload.toString(Charsets.UTF_8) to checked.signerFingerprintHex.ifBlank { null }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.status(TAG, "inbound signature verification failed; keeping unverified", e)
        }.getOrDefault(provisional to null)
    }

    /** Decrypts an encrypted frame into a stored message; null when it stays locked. */
    // Native PGP / Base64 errors leave the ciphertext stored so the reader can retry later.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun storeEncrypted(
        msg: MailSocket.InboundMsg,
        deliveredTo: String,
        folder: MailFolder,
        raw: ByteArray,
        identity: MailIdentity?,
        passphrase: String?,
        senderKeyResolver: suspend (String) -> String?,
    ): StoredMessage? {
        if (passphrase == null || identity == null) return null
        return try {
            val pgpB64 = MimeCodec.extractPgpPayloadB64(raw)
            val pgpBytes = if (pgpB64 != null) Base64.decode(pgpB64, Base64.DEFAULT) else raw
            val provisional = PgpCrypto.decrypt(pgpBytes, identity.secretArmor, passphrase).toString(Charsets.UTF_8)
            val (_, _, claimedFrom) = MimeCodec.parseMime(provisional)
            val senderAddr = AddressValidator.extractAddress(claimedFrom)
            val (mime, verified) = verifyInboundSender(
                senderAddr,
                pgpBytes,
                identity.secretArmor,
                passphrase,
                provisional,
                senderKeyResolver,
            )
            val (subject, body, from, html) = MimeCodec.parseMime(mime)
            StoredMessage(
                id = msg.id,
                from = from,
                toJson = deliveredTo,
                dateMillis = System.currentTimeMillis(),
                messageId = msg.id,
                blobBase64 = Base64.encodeToString(raw, Base64.NO_WRAP),
                decryptedBody = body,
                decryptedSubject = subject,
                verifiedSigner = verified,
                unencrypted = false,
                folder = folder,
                decryptedHtml = html,
                deliveredTo = deliveredTo,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.status(TAG, "inbound decrypt failed; storing encrypted blob", e)
            null
        }
    }

    suspend fun store(context: Context, msg: MailSocket.InboundMsg) {
        val app = context.applicationContext
        val repo = MailRepository.get(app)
        val identity = Identities.forDelivery(app, msg.deliveredTo)
        store(
            msg = msg,
            repo = repo,
            identity = identity,
            passphraseProvider = { KeyManager(app).getKeyPassphrase() },
            senderKeyResolver = { SenderKeys.resolve(app, it) },
        )
    }

    /**
     * Testable core of [store]: [identity]/[passphraseProvider]/
     * [senderKeyResolver] are resolved by the production entry point above;
     * tests inject fakes so no Keystore/SQLCipher/socket is touched.
     */
    internal suspend fun store(
        msg: MailSocket.InboundMsg,
        repo: MailStore,
        identity: MailIdentity?,
        passphraseProvider: () -> String?,
        senderKeyResolver: suspend (String) -> String?,
    ) {
        val existing = repo.messageDao().get(msg.id)
        if (existing != null && (existing.decryptedBody != null || existing.unencrypted)) {
            // Re-delivery of an already stored/decrypted message: preserve user's
            // read state, folder (e.g. Trash), and original arrival timestamp.
            return
        }
        val deliveredTo = msg.deliveredTo.ifBlank { identity?.address.orEmpty() }
        val folder = if (msg.flags.spam) MailFolder.SPAM else MailFolder.INBOX
        val raw = msg.raw
        if (msg.flags.unencrypted) {
            storeUnencrypted(msg, repo, existing, deliveredTo, folder)
            return
        }
        val passphrase = runCatching { passphraseProvider() }
            .onFailure { e ->
                if (e is CancellationException) throw e
                Log.status(TAG, "failed reading key passphrase on inbound", e)
            }
            .getOrNull()
        val stored = storeEncrypted(msg, deliveredTo, folder, raw, identity, passphrase, senderKeyResolver)
        if (existing != null) {
            stored?.let {
                repo.messageDao().upsert(
                    it.copy(isRead = existing.isRead, folder = existing.folder, dateMillis = existing.dateMillis),
                )
            }
            return
        }
        repo.messageDao().upsert(
            stored ?: StoredMessage(
                id = msg.id,
                from = "",
                toJson = deliveredTo,
                dateMillis = System.currentTimeMillis(),
                messageId = msg.id,
                blobBase64 = Base64.encodeToString(raw, Base64.NO_WRAP),
                unencrypted = false,
                folder = folder,
                deliveredTo = deliveredTo,
            ),
        )
    }

    private suspend fun storeUnencrypted(
        msg: MailSocket.InboundMsg,
        repo: MailStore,
        existing: StoredMessage?,
        deliveredTo: String,
        folder: MailFolder,
    ) {
        val (subject, body, from, html) = MimeCodec.parseMime(msg.raw.toString(Charsets.UTF_8))
        repo.messageDao().upsert(
            StoredMessage(
                id = msg.id,
                from = from,
                toJson = deliveredTo,
                dateMillis = existing?.dateMillis ?: System.currentTimeMillis(),
                messageId = msg.id,
                blobBase64 = "",
                decryptedBody = body,
                decryptedSubject = subject,
                unencrypted = true,
                isRead = existing?.isRead ?: false,
                folder = existing?.folder ?: folder,
                decryptedHtml = html,
                deliveredTo = deliveredTo,
            ),
        )
    }
}
