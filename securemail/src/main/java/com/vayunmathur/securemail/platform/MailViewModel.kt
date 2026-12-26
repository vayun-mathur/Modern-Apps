package com.vayunmathur.securemail.platform

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.biometric.unlockDatabaseWithBiometrics
import com.vayunmathur.library.log.Log
import com.vayunmathur.securemail.data.Identities
import com.vayunmathur.securemail.data.MailConfig
import com.vayunmathur.securemail.data.MailFolder
import com.vayunmathur.securemail.data.MailRepository
import com.vayunmathur.securemail.data.StoredMessagePreview
import com.vayunmathur.securemail.domain.mail.AddressValidator
import com.vayunmathur.securemail.domain.mail.KeyLookupPolicy
import com.vayunmathur.securemail.network.MailSocket
import com.vayunmathur.securemail.platform.crypto.KeyManager
import com.vayunmathur.securemail.service.MailSocketService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Aggregate UI state for SecureMail. */
data class MailUiState(
    val onboarded: Boolean = false,
    val locked: Boolean = true,
    val address: String = "",
    val fingerprintHex: String = "",
    val socketConnected: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val busy: Boolean = false,
    /** Exported public key awaiting user copy/share (Settings). */
    val exportArmor: String? = null,
)

private const val TAG = "MailViewModel"
private const val MIN_PASSPHRASE_LENGTH = 8

/**
 * Owns identity, decryption, send gating, and the socket lifecycle.
 * Decrypt + private-key reads happen on Dispatchers.IO and only while unlocked.
 */
class MailViewModel(
    app: Application,
    internal val repo: com.vayunmathur.securemail.data.MailStore,
) : AndroidViewModel(app) {
    /** Production constructor used by `by viewModels()` (reflective lookup). */
    constructor(app: Application) : this(app, MailRepository.get(app))

    private val config = MailConfig(app)
    private val keyManager = KeyManager(app)

    var state by mutableStateOf(
        MailUiState(
            // Single source of truth is the DataStore settings flow below
            // (address present = onboarded). Keystore alone must NOT imply
            // onboarded: a present key with no address is a broken state
            // (backup skew) that must land on Onboarding, not Lock.
            onboarded = false,
            locked = false,
        ),
    )
        private set

    val messages = repo.messageDao().observeAll()

    /** Full row for one message (reader), loaded by id — not from the list. */
    fun messageFlow(id: String) = repo.messageDao().observeById(id)
    val outboxCount = repo.outboxDao().observeCount()
    val outboxMessages = repo.outboxDao().observeAll()

    /** Own addresses: primary first, then aliases by creation time. */
    val identities = repo.identityDao().observeAll()
    val drafts = DraftsController(repo, viewModelScope) { draftFrom ?: state.address }
    private val aliases = AliasController(repo)

    /**
     * Live messages for [folder] (the folder carried by the Inbox route).
     * Outbox is not a folder — it renders from [outboxMessages] directly.
     */
    fun folderMessages(folder: MailFolder) = repo.messageDao().observeFolder(folder)

    private val loadedLock = Any()
    private var hasLoadedSettings = false
    private var hasLoadedInbox = false
    private var inboxCollectionStarted = false
    private val _hasLoaded = MutableStateFlow(false)
    private val _inboxMessages = MutableStateFlow<List<StoredMessagePreview>>(emptyList())

    /**
     * Flips true once initial account settings (DataStore) and, when onboarded
     * and unlocked, initial Inbox messages (Room) have emitted at least once
     * (even when empty), so [Route.Loading] never flashes Onboarding or
     * "No mail yet.".
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    /** Hydrated INBOX messages; populated before [hasLoaded] resolves to Inbox. */
    val inboxMessages: StateFlow<List<StoredMessagePreview>> = _inboxMessages.asStateFlow()

    private fun updateHasLoadedLocked() {
        val ready = hasLoadedSettings && (!state.onboarded || state.locked || hasLoadedInbox)
        if (ready) {
            _hasLoaded.value = true
        }
    }

    /** Starts collecting the INBOX folder stream into [inboxMessages] once. */
    internal fun ensureInboxLoaded() {
        val shouldLaunch = synchronized(loadedLock) {
            if (inboxCollectionStarted) {
                false
            } else {
                inboxCollectionStarted = true
                true
            }
        }
        if (!shouldLaunch) return
        viewModelScope.launch(Dispatchers.IO) {
            repo.messageDao().observeFolder(MailFolder.INBOX).collect { list ->
                _inboxMessages.value = list
                synchronized(loadedLock) {
                    hasLoadedInbox = true
                    updateHasLoadedLocked()
                }
            }
        }
    }

    internal fun setHasLoadedForTest(loaded: Boolean) {
        synchronized(loadedLock) {
            _hasLoaded.value = loaded
        }
    }

    // ------------------------------------------------------------------
    // Compose draft: recipients survive picker navigation (ViewModel, not
    // local remember — the form is disposed when the picker opens).
    // ------------------------------------------------------------------

    /** Draft recipients (To) for the compose screen. */
    var draftTo by mutableStateOf(listOf<String>())
        private set

    /** Draft recipients (Cc) for the compose screen. */
    var draftCc by mutableStateOf(listOf<String>())
        private set

    /** Draft recipients (Bcc) for the compose screen. */
    var draftBcc by mutableStateOf(listOf<String>())
        private set

    /** Own address the draft sends from; null = primary. */
    var draftFrom by mutableStateOf<String?>(null)

    /** Seeds the draft recipients and sender (reply prefill, share-intent entry, reopened draft). */
    fun seedDraft(
        to: List<String> = emptyList(),
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        from: String? = null,
    ) {
        draftTo = to.filter { it.isNotBlank() }.distinct()
        draftCc = cc.filter { it.isNotBlank() }.distinct()
        draftBcc = bcc.filter { it.isNotBlank() }.distinct()
        draftFrom = from?.takeIf { it.isNotBlank() }
    }

    /** Clears the draft after a successful send. */
    fun clearDraft() {
        draftTo = emptyList()
        draftCc = emptyList()
        draftBcc = emptyList()
        draftFrom = null
    }

    /** Adds a recipient chip to To/Cc/Bcc (0/1/2); returns false when invalid/duplicate. */
    fun addDraftRecipient(target: Int, address: String): Boolean {
        val clean = address.trim().lowercase()
        if (!AddressValidator.isValidAddress(clean)) return false
        when (target) {
            1 -> if (draftCc.any { it.equals(clean, ignoreCase = true) }) return false else draftCc += clean
            2 -> if (draftBcc.any { it.equals(clean, ignoreCase = true) }) return false else draftBcc += clean
            else -> if (draftTo.any { it.equals(clean, ignoreCase = true) }) return false else draftTo += clean
        }
        return true
    }

    /** Removes a recipient chip from To/Cc/Bcc (0/1/2). */
    fun removeDraftRecipient(target: Int, address: String) {
        when (target) {
            1 -> draftCc -= address
            2 -> draftBcc -= address
            else -> draftTo -= address
        }
    }

    internal fun io(block: suspend () -> Unit) {
        viewModelScope.launch(Dispatchers.IO) { block() }
    }

    /**
     * In-memory S2K passphrase for the PGP secret ring. Sealed in
     * Keystore-wrapped storage at claim time ([KeyManager.storeKeyPassphrase])
     * and loaded here on first need — the user enters it once at setup (and
     * keeps it for account recovery) and is never asked again.
     */
    @Volatile
    private var passphraseCache: String? = null

    fun emptyTrash() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.messageDao().emptyTrash() }
            state = state.copy(message = "Trash emptied.")
        }
    }

    /** Test seam: defaults to the Keystore-sealed passphrase. */
    internal var passphraseLoader: () -> String? = { keyManager.getKeyPassphrase() }

    private fun requirePassphrase(): String =
        passphraseCache ?: passphraseLoader()?.also { passphraseCache = it }
            ?: error("No key passphrase stored.")

    init {
        config.settings
            .onEach { s ->
                val nextLocked = if (!s.isConfigured) false else state.locked
                state = state.copy(
                    address = s.address,
                    fingerprintHex = s.fingerprintHex,
                    onboarded = s.isConfigured,
                    locked = nextLocked,
                )
                if (s.isConfigured && !nextLocked) {
                    ensureInboxLoaded()
                }
                synchronized(loadedLock) {
                    hasLoadedSettings = true
                    updateHasLoadedLocked()
                }
            }
            .launchIn(viewModelScope)
        // Live relay status: the socket flips this directly, so the UI never
        // polls a stale flag (which is why it used to say "offline" forever).
        MailSocket.connectedFlow
            .onEach { up -> state = state.copy(socketConnected = up) }
            .launchIn(viewModelScope)
        viewModelScope.launch(Dispatchers.IO) { Identities.ensureMigrated(getApplication()) }
    }

    // ------------------------------------------------------------------
    // Identity: claim + unlock
    // ------------------------------------------------------------------

    /**
     * Generates the PGP identity and claims the address over the relay socket
     * (signed SUB). Nothing is persisted unless the relay accepts the claim, so
     * a taken address can never be silently overwritten. On success the caller
     * must run the biometric gate immediately ([onClaimed] → `unlockIfReady`):
     * protection enrolls at setup, not on next launch.
     */
    fun claimAddress(
        localPart: String,
        passphrase: String,
        onClaimed: () -> Unit = {},
    ) {
        val address = AddressValidator.canonicalAddress(localPart)
        if (address == null) {
            state = state.copy(error = "Use 3–64 lowercase letters, digits, dots or dashes.")
            return
        }
        if (passphrase.length < MIN_PASSPHRASE_LENGTH) {
            state = state.copy(error = "Use a passphrase of at least 8 characters.")
            return
        }
        state = state.copy(busy = true, error = null, message = "Generating your key…")
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    MailSocketService.start(getApplication())
                    aliases.awaitRelay() ?: error("Relay offline — check connection.")
                    val created = aliases.claim(address, passphrase, label = "", isPrimary = true)
                        ?: error("Address already taken.")
                    // Seal the S2K passphrase only after the claim succeeds: a
                    // Keystore key without an address is the broken state that
                    // must land on Onboarding.
                    keyManager.storeKeyPassphrase(passphrase)
                    keyManager.storeOwnAddress(address)
                    config.setIdentity(address, created.publicArmor, created.fingerprintHex)
                    passphraseCache = passphrase
                    address
                }.onFailure { if (it is CancellationException) throw it }
            }
            state = outcome.fold(
                onSuccess = {
                    // Land LOCKED, not open: Navigation routes to Lock, whose
                    // Unlock button runs the biometric gate immediately — the
                    // user enrolls protection at setup, not next launch.
                    state.copy(
                        busy = false,
                        locked = true,
                        onboarded = true,
                        message = "Address $it claimed.",
                    ).also { onClaimed() }
                },
                onFailure = {
                    Log.status(TAG, "claim failed", it)
                    state.copy(busy = false, error = it.toMailStateError(getApplication()))
                },
            )
        }
    }

    /**
     * Creates a random readable alias (`adjective-noun-NNNN@maemail.org`) that
     * delivers to this inbox and can be sent from.
     */
    fun createAlias(label: String) {
        state = state.copy(busy = true, error = null)
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { aliases.createRandom(requirePassphrase(), label) }
                    .onFailure { if (it is CancellationException) throw it }
            }
            state = outcome.fold(
                onSuccess = { state.copy(busy = false, message = "Alias $it created.") },
                onFailure = {
                    Log.status(TAG, "createAlias failed", it)
                    state.copy(busy = false, error = it.toMailStateError(getApplication()))
                },
            )
        }
    }

    /**
     * Disabled aliases drop out of the From picker and are no longer SUBbed on
     * the next reconnect; the relay holds their mail until re-enabled.
     */
    fun setAliasDisabled(address: String, disabled: Boolean) =
        io { repo.identityDao().setDisabled(address, disabled) }

    /**
     * First unlock attempt from MainActivity: checks Keystore identity off the
     * main thread; if no identity exists there is nothing to gate, otherwise
     * prompt biometrics before composition starts.
     */
    fun unlockIfReady(
        activity: FragmentActivity,
        onUnlocked: () -> Unit,
        onLocked: () -> Unit,
    ) {
        viewModelScope.launch {
            val hasIdentity = withContext(Dispatchers.IO) { keyManager.hasIdentity() }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (!hasIdentity) {
                state = state.copy(locked = false)
                if (state.onboarded) ensureInboxLoaded()
                synchronized(loadedLock) { updateHasLoadedLocked() }
                onUnlocked()
                return@launch
            }
            unlockDatabaseWithBiometrics(
                activity,
                onSuccess = {
                    state = state.copy(locked = false)
                    if (state.onboarded) ensureInboxLoaded()
                    onUnlocked()
                },
                onFailure = { message ->
                    state = state.copy(
                        locked = true,
                        error = message ?: "Unlock to read your mail.",
                    )
                    synchronized(loadedLock) { updateHasLoadedLocked() }
                    onLocked()
                },
            )
        }
    }

    /** Manual unlock from the Lock screen. */
    fun unlock(activity: FragmentActivity) {
        unlockDatabaseWithBiometrics(
            activity,
            onSuccess = {
                state = state.copy(locked = false, error = null)
                if (state.onboarded) ensureInboxLoaded()
            },
            onFailure = { message ->
                state = state.copy(error = message ?: "Unlock to read your mail.")
            },
        )
    }

    fun exportPublicKey() {
        viewModelScope.launch {
            // The public half was persisted in the clear at claim time (MailConfig) —
            // it is public by design, so no key unwrapping needed.
            val armor = withContext(Dispatchers.IO) {
                runCatching {
                    config.settings.first().publicArmor.ifBlank { null }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.status(TAG, "exportPublicKey read failed", e)
                }.getOrNull()
            }
            state = state.copy(exportArmor = armor, error = if (armor != null) null else "Unlock first.")
        }
    }

    fun forgetIdentity() {
        viewModelScope.launch {
            passphraseCache = null
            clearDraft()
            MailSocket.stop()
            runCatching { MailSocketService.stop(getApplication()) }
                .onFailure { e -> Log.status(TAG, "stopping relay service failed", e) }
            withContext(Dispatchers.IO) {
                keyManager.clear()
                config.clear()
                repo.identityDao().deleteAll()
                repo.messageDao().deleteAllMessages()
                repo.outboxDao().deleteAll()
                repo.keyDao().deleteAll()
            }
            state = MailUiState()
        }
    }

    // ------------------------------------------------------------------
    // Inbound: decrypt (arrival is handled by InboundStore)
    // ------------------------------------------------------------------

    /** Decrypts one stored message in memory; never writes plaintext to the server. */
    fun decryptStored(id: String) {
        viewModelScope.launch {
            val failure = withContext(Dispatchers.IO) {
                runCatching {
                    decryptStoredMessage(repo, id, ::requirePassphrase)
                }.onFailure { if (it is CancellationException) throw it }.exceptionOrNull()
            }
            if (failure != null) {
                state = state.copy(error = "Could not decrypt this message.")
                Log.status(TAG, "decryptStored failed", failure)
            }
        }
    }

    // ------------------------------------------------------------------
    // Outbound: trust gate + publish
    // ------------------------------------------------------------------

    /**
     * Resolves trust for every recipient: vault cache → live socket directory
     * (own domain) → WKD advanced/direct (external). No other discovery.
     */
    suspend fun resolveTrust(addresses: List<String>): List<KeyLookupPolicy.RecipientTrust> =
        withContext(Dispatchers.IO) {
            addresses.map { resolveSingleRecipientTrust(repo, it) }
        }

    /**
     * Sends a message: encrypts per-recipient on device to every WKD key found,
     * publishes over the live socket when up, else queues to the outbox worker.
     */
    fun send(
        to: List<String>,
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        subject: String,
        body: String,
        inReplyTo: String? = null,
        from: String? = null,
        onDone: (sent: Boolean) -> Unit = {},
    ) {
        val request = OutboundSendRequest(
            recipients = (to + cc + bcc).map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct(),
            subject = subject,
            body = body,
            inReplyTo = inReplyTo,
            from = from,
        )
        state = state.copy(busy = true, error = null)
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    executeSend(repo, request, ::requirePassphrase, ::resolveTrust)
                }.onFailure { if (it is CancellationException) throw it }
            }
            state = outcome.fold(
                onSuccess = { msg ->
                    state.copy(busy = false, message = msg).also { onDone(true) }
                },
                onFailure = {
                    Log.status(TAG, "send failed", it)
                    state.copy(busy = false, error = it.toMailStateError(getApplication())).also { onDone(false) }
                },
            )
        }
    }

    /** Drains the local outbox straight to the server over the live socket. */
    fun retryOutbox() {
        viewModelScope.launch {
            if (!MailSocket.connected) {
                state = state.copy(error = "Relay offline — kept in outbox.")
                return@launch
            }
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    OutboxRetry(repo, ::requirePassphrase) { resolveSenderIdentity(repo, it) }.retryAll()
                }.onFailure { if (it is CancellationException) throw it }
            }
            state = outcome.fold(
                onSuccess = { (sent, failed) ->
                    when {
                        failed == 1 -> state.copy(error = "1 message still queued.")
                        failed > 1 -> state.copy(error = "$failed messages still queued.")
                        sent == 1 -> state.copy(message = "Sent 1 message.")
                        sent > 1 -> state.copy(message = "Sent $sent messages.")
                        else -> state.copy(message = "Outbox is empty.")
                    }
                },
                onFailure = {
                    Log.status(TAG, "retryOutbox failed", it)
                    state.copy(error = it.toMailStateError(getApplication()))
                },
            )
        }
    }

    // ------------------------------------------------------------------
    // Sync + misc
    // ------------------------------------------------------------------

    fun refresh() {
        viewModelScope.launch {
            state = state.copy(socketConnected = MailSocket.connected, error = null)
        }
    }

    fun dismissMessages() {
        state = state.copy(message = null, error = null, exportArmor = null)
    }
}
