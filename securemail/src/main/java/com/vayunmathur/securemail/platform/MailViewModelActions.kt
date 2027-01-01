package com.vayunmathur.securemail.platform

import android.app.Application
import android.util.Base64
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.friendlyError
import com.vayunmathur.securemail.data.CachedKey
import com.vayunmathur.securemail.data.Identities
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.MailIdentity
import com.vayunmathur.securemail.data.MailStore
import com.vayunmathur.securemail.data.OutboxMessage
import com.vayunmathur.securemail.data.SenderKeys
import com.vayunmathur.securemail.data.StoredMessage
import com.vayunmathur.securemail.domain.mail.AddressValidator
import com.vayunmathur.securemail.domain.mail.KeyLookupPolicy
import com.vayunmathur.securemail.domain.mail.MessageEnvelope
import com.vayunmathur.securemail.domain.mail.MimeCodec
import com.vayunmathur.securemail.domain.pgp.PgpCrypto
import com.vayunmathur.securemail.network.KeyLookupHttp
import com.vayunmathur.securemail.network.MailSocket
import kotlinx.coroutines.CancellationException
import java.util.UUID

private const val ACTIONS_TAG = "MailViewModel"

/** Moves messages to the trash folder. */
fun MailViewModel.moveToTrash(ids: List<String>) = moveTo(ids, MailFolder.TRASH)

/** Moves messages to [folder]. */
fun MailViewModel.moveTo(
    ids: List<String>,
    folder: MailFolder,
) = io { repo.messageDao().moveTo(ids, folder) }

/** Restores messages from trash to the inbox. */
fun MailViewModel.restoreFromTrash(ids: List<String>) = moveTo(ids, MailFolder.INBOX)

/** Permanently deletes messages. */
fun MailViewModel.deleteForever(ids: List<String>) = io { repo.messageDao().deleteAll(ids) }

/** Sets the read flag on messages. */
fun MailViewModel.setRead(
    ids: List<String>,
    read: Boolean,
) = io { repo.messageDao().setRead(ids, read) }

/** Marks one message read. */
fun MailViewModel.markRead(id: String) = io { repo.messageDao().markRead(id) }

/** Extracts the raw PGP bytes from an RFC 3156 multipart/encrypted envelope. */
internal fun extractPgpPayload(envelope: ByteArray): ByteArray? {
    val b64 = MimeCodec.extractPgpPayloadB64(envelope) ?: return null
    return try {
        Base64.decode(b64, Base64.DEFAULT)
    } catch (e: IllegalArgumentException) {
        Log.status(ACTIONS_TAG, "invalid base64 in PGP/MIME envelope", e)
        null
    }
}

/** The list-display envelope for a stored message. */
fun MailViewModel.envelopeOf(stored: StoredMessage): MessageEnvelope =
    MessageEnvelope(
        id = stored.id,
        from = stored.from,
        to =
            runCatching {
                stored.toJson
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
            }.getOrDefault(listOf(state.address)),
        dateMillis = stored.dateMillis,
        messageId = stored.messageId,
        unencrypted = stored.unencrypted,
    )

/**
 * Maps a failed operation to the text stored in [MailUiState.error].
 *
 * This module raises its own known domain conditions with `error(...)`
 * (relay offline, address taken, disabled sender, key changed, no stored
 * passphrase, ...): those messages are user-authored and actionable, so keep
 * them verbatim. Every other throwable is mapped through [friendlyError].
 */
internal fun Throwable.toMailStateError(app: Application): String =
    (this as? IllegalStateException)?.message?.takeIf { it.isNotBlank() }
        ?: app.friendlyError(this)

/** The own identity to send from ([from] or the primary); rejects disabled aliases. */
internal suspend fun resolveSenderIdentity(
    repo: MailStore,
    from: String?,
): MailIdentity {
    val identity =
        Identities.forDelivery(repo.identityDao(), from)
            ?: error("Set up your address first.")
    if (identity.disabled) error("${identity.address} is disabled.")
    return identity
}

/** Caches one resolved recipient public key in the vault. */
internal suspend fun cacheRecipientKey(
    repo: MailStore,
    address: String,
    armor: String,
    fingerprint: String,
    source: KeyLookupPolicy.KeySource,
) {
    repo.keyDao().upsert(
        CachedKey(
            address = address,
            armoredPublic = armor,
            fingerprintHex = fingerprint,
            source = source.toString(),
            updatedMillis = System.currentTimeMillis(),
        ),
    )
}

/** Resolves trust for a single recipient: vault cache → live socket directory → WKD. */
internal suspend fun resolveSingleRecipientTrust(
    repo: MailStore,
    address: String,
): KeyLookupPolicy.RecipientTrust {
    val clean = address.trim().lowercase()
    repo.keyDao().get(clean)?.let { cached ->
        return KeyLookupPolicy.RecipientTrust(
            address = clean,
            hasKey = true,
            source = KeyLookupPolicy.KeySource.Cached,
            fingerprintHex = cached.fingerprintHex,
        )
    }
    if (AddressValidator.isOwnDomain(clean)) {
        resolveOwnDirectoryKey(repo, clean)?.let { return it }
    }
    resolveWkdKey(repo, clean)?.let { return it }
    return KeyLookupPolicy.RecipientTrust(clean, hasKey = false, source = KeyLookupPolicy.KeySource.None)
}

private suspend fun resolveOwnDirectoryKey(
    repo: MailStore,
    clean: String,
): KeyLookupPolicy.RecipientTrust? {
    val socketHit =
        runCatching { MailSocket.getKey(clean) }
            .onFailure { e ->
                if (e is CancellationException) throw e
                Log.status(ACTIONS_TAG, "own-directory key lookup failed", e)
            }.getOrNull()
    val armor = socketHit?.armoredPublic ?: return null
    val fp =
        runCatching { PgpCrypto.fingerprintHex(armor) }
            .onFailure { e -> Log.status(ACTIONS_TAG, "fingerprint extraction failed for directory key", e) }
            .getOrNull()
            ?: return null
    cacheRecipientKey(repo, clean, armor, fp, KeyLookupPolicy.KeySource.OwnDirectory)
    return KeyLookupPolicy.RecipientTrust(
        address = clean,
        hasKey = true,
        source = KeyLookupPolicy.KeySource.OwnDirectory,
        fingerprintHex = fp,
    )
}

private suspend fun resolveWkdKey(
    repo: MailStore,
    clean: String,
): KeyLookupPolicy.RecipientTrust? {
    val url = KeyLookupPolicy.wkdProxyUrl(clean) ?: return null
    val wkd = KeyLookupHttp.fetchWkdKey(url) ?: return null
    val fp =
        runCatching { PgpCrypto.fingerprintHex(wkd) }
            .onFailure { e -> Log.status(ACTIONS_TAG, "fingerprint extraction failed for WKD key", e) }
            .getOrNull()
            ?: return null
    cacheRecipientKey(repo, clean, wkd, fp, KeyLookupPolicy.KeySource.Wkd)
    return KeyLookupPolicy.RecipientTrust(
        address = clean,
        hasKey = true,
        source = KeyLookupPolicy.KeySource.Wkd,
        fingerprintHex = fp,
    )
}

/** Outbound send payload passed from [MailViewModel.send] to [executeSend]. */
internal data class OutboundSendRequest(
    val recipients: List<String>,
    val subject: String,
    val body: String,
    val inReplyTo: String?,
    val from: String?,
)

/** Encrypts per-recipient where keys exist, publishes or queues to outbox, and records Sent copy. */
internal suspend fun executeSend(
    repo: MailStore,
    request: OutboundSendRequest,
    requirePassphrase: () -> String,
    resolveTrust: suspend (List<String>) -> List<KeyLookupPolicy.RecipientTrust>,
): String {
    val sender = resolveSenderIdentity(repo, request.from)
    val trust = resolveTrust(request.recipients)
    when (val decision = KeyLookupPolicy.decide(trust)) {
        is KeyLookupPolicy.SendDecision.NeedsKeyChangeAck ->
            error("Key changed for ${decision.changed.first().address}.")
        is KeyLookupPolicy.SendDecision.UnencryptedFallback -> Unit
        KeyLookupPolicy.SendDecision.Encrypted -> Unit
    }
    val encryptedTo = trust.filter { it.hasKey }
    val plainTo = trust.filter { !it.hasKey }.map { it.address }
    val mime = buildMimeBody(sender.address, request.subject, request.body)
    val ownPassphrase = requirePassphrase()
    val queued =
        publishEncryptedRecipients(repo, sender, encryptedTo, mime, ownPassphrase, request) +
            publishPlainRecipients(repo, sender, plainTo, mime, request)
    storeSentCopy(repo, sender.address, request.recipients, request.subject, request.body, plainTo.isNotEmpty())
    return when {
        queued == 1 -> "Queued 1 message in Outbox."
        queued > 1 -> "Queued $queued messages in Outbox."
        else -> "Sent."
    }
}

private suspend fun publishEncryptedRecipients(
    repo: MailStore,
    sender: MailIdentity,
    encryptedTo: List<KeyLookupPolicy.RecipientTrust>,
    mime: ByteArray,
    ownPassphrase: String,
    request: OutboundSendRequest,
): Int {
    var queued = 0
    for (recipient in encryptedTo) {
        val cached = repo.keyDao().get(recipient.address) ?: continue
        val raw = PgpCrypto.encryptSigned(mime, cached.armoredPublic, sender.secretArmor, ownPassphrase)
        val blob = buildEncryptedBody(raw)
        if (!MailSocket.publish(sender.address, recipient.address, blob)) {
            queueOutboxEntry(repo, sender.address, listOf(recipient.address), request)
            queued++
        }
    }
    return queued
}

private suspend fun publishPlainRecipients(
    repo: MailStore,
    sender: MailIdentity,
    plainTo: List<String>,
    mime: ByteArray,
    request: OutboundSendRequest,
): Int {
    var queued = 0
    for (address in plainTo) {
        if (!MailSocket.publish(sender.address, address, mime, unencrypted = true)) {
            queueOutboxEntry(repo, sender.address, listOf(address), request)
            queued++
        }
    }
    return queued
}

/** Records our own composition in the Sent folder; failures are logged without failing send. */
internal suspend fun storeSentCopy(
    repo: MailStore,
    from: String,
    to: List<String>,
    subject: String,
    body: String,
    unencrypted: Boolean,
) {
    runCatching {
        repo.messageDao().upsert(
            StoredMessage(
                id = "sent-${UUID.randomUUID()}",
                from = from,
                toJson = to.joinToString(","),
                dateMillis = System.currentTimeMillis(),
                messageId = MimeCodec.newMessageId(),
                blobBase64 = "",
                decryptedBody = body,
                decryptedSubject = subject.ifBlank { "(no subject)" },
                unencrypted = unencrypted,
                folder = MailFolder.SENT,
            ),
        )
    }.onFailure { e ->
        if (e is CancellationException) throw e
        Log.status(ACTIONS_TAG, "failed to store sent copy", e)
    }
}

private suspend fun queueOutboxEntry(
    repo: MailStore,
    from: String,
    to: List<String>,
    request: OutboundSendRequest,
) {
    repo.outboxDao().insert(
        OutboxMessage(
            toJson = to.joinToString(","),
            subject = request.subject,
            body = request.body,
            inReplyTo = request.inReplyTo,
            createdMillis = System.currentTimeMillis(),
            fromAddress = from,
        ),
    )
}

/** Decrypts one stored message in memory and caches the decrypted text in the local SQLCipher vault. */
internal suspend fun decryptStoredMessage(
    repo: MailStore,
    id: String,
    requirePassphrase: () -> String,
) {
    val stored = repo.messageDao().get(id) ?: return
    if (stored.decryptedBody != null || stored.unencrypted) return
    val passphrase = requirePassphrase()
    val ownSecret =
        Identities
            .forDelivery(repo.identityDao(), stored.deliveredTo)
            ?.secretArmor ?: return
    val raw = Base64.decode(stored.blobBase64, Base64.NO_WRAP)
    val pgpBytes = extractPgpPayload(raw) ?: raw
    val provisional = PgpCrypto.decrypt(pgpBytes, ownSecret, passphrase).toString(Charsets.UTF_8)
    val (_, _, from) = MimeCodec.parseMime(provisional)
    val senderAddr = AddressValidator.extractAddress(from)
    val (mime, verified) = verifySenderSignature(repo, senderAddr, pgpBytes, ownSecret, passphrase, provisional)
    val (subject, body, resolvedFrom, html) = MimeCodec.parseMime(mime)
    repo.messageDao().storeDecrypted(id, body, subject, verified = verified, html = html)
    if (resolvedFrom.isNotBlank()) {
        repo.messageDao().updateFrom(id, resolvedFrom)
    }
}

private suspend fun verifySenderSignature(
    repo: MailStore,
    senderAddr: String,
    pgpBytes: ByteArray,
    ownSecret: String,
    passphrase: String,
    provisional: String,
): Pair<String, String?> {
    if (senderAddr.isEmpty()) return provisional to null
    val senderKey = SenderKeys.resolve(senderAddr, repo) ?: return provisional to null
    return runCatching {
        val checked = PgpCrypto.decryptVerify(pgpBytes, ownSecret, passphrase, senderKey)
        checked.payload.toString(Charsets.UTF_8) to checked.signerFingerprintHex.ifBlank { null }
    }.onFailure { e ->
        if (e is CancellationException) throw e
        Log.status(ACTIONS_TAG, "signature verification failed; keeping unverified", e)
    }.getOrDefault(provisional to null)
}
