package com.vayunmathur.email.platform

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.email.data.Attachment
import com.vayunmathur.email.data.EmailAccount
import com.vayunmathur.email.data.EmailMessage
import com.vayunmathur.email.data.EmailPreview
import com.vayunmathur.email.data.EmailRepository
import com.vayunmathur.email.data.EmailSyncState
import com.vayunmathur.email.data.EmailSyncWorker
import com.vayunmathur.email.data.OutboxEntry
import com.vayunmathur.email.intents.EmailIntentContract
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
/** ViewModel backing the email screens with list, thread and composer state. */
class EmailViewModel internal constructor(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
    private val accountsDaoOverride: com.vayunmathur.email.data.EmailAccountDao?,
    private val queriesDaoOverride: com.vayunmathur.email.data.EmailQueryDao?,
) : AndroidViewModel(application), MessageListActions, MessageThreadActions {

    @JvmOverloads
    constructor(
        application: Application,
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
    ) : this(application, savedStateHandle, null, null)

    private val repository = EmailRepository.get(application)
    private val accountsDao: com.vayunmathur.email.data.EmailAccountDao
        get() = accountsDaoOverride ?: repository.getDatabase().accountDao()
    private val messagesDao: com.vayunmathur.email.data.EmailMessageDao
        get() = repository.getDatabase().messageDao()
    private val queriesDao: com.vayunmathur.email.data.EmailQueryDao
        get() = queriesDaoOverride ?: repository.getDatabase().queryDao()
    private val outboxDao: com.vayunmathur.email.data.EmailOutboxDao
        get() = repository.getDatabase().outboxDao()
    private val emailManager = EmailManager()
    private val appContext = application.applicationContext

    /**
     * Lazily acquires a DAO-backed list flow on [Dispatchers.IO] without
     * letting database construction block the main thread or throw out of this
     * constructor (#939). Resolving a DAO builds the Room database — SQLCipher
     * passphrase decryption in the shared Room layer — which throws on a device
     * whose AndroidKeyStore key has been invalidated (OS upgrade / lock-screen
     * change / data restore). Construction failure degrades to the same empty
     * list as an open failure at collection time.
     */
    private fun <T> dbFlowOrEmpty(
        step: String,
        onBuildFailure: () -> Unit = {},
        source: () -> Flow<List<T>>,
    ): Flow<List<T>> = flow {
        val upstream = try {
            withContext(Dispatchers.IO) { source() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Log.status("EmailViewModel", "$step unavailable; database failed to build", failure)
            onBuildFailure()
            emit(emptyList())
            return@flow
        }
        emitAll(upstream)
    }

    // Lazy for the same #939 reason as [dbFlowOrEmpty]: resolving the outbox
    // DAO at construction time builds the database synchronously.
    val draftsActions: EmailDraftActions by lazy {
        EmailDraftActions(viewModelScope, repository.getDatabase().outboxDao())
    }
    val send = EmailSendActions(viewModelScope, appContext, emailManager)
    val aiSummaryHelper = AiSummaryHelper(appContext)

    private val selectionLock = Any()
    private var hasResolvedInitialAccount = savedStateHandle.contains(KEY_SELECTED_ACCOUNT)

    private val _hasLoadedAccounts = MutableStateFlow(false)
    private val _hasLoadedMessages = MutableStateFlow(false)
    private val _hasInitializedAccount = MutableStateFlow(hasResolvedInitialAccount)

    /**
     * Flips true once initial Room accounts, account selection, and inbox
     * messages have emitted at least once — even when empty.
     */
    val hasLoaded: StateFlow<Boolean> =
        combine(_hasLoadedAccounts, _hasLoadedMessages, _hasInitializedAccount) { acc, msgs, initDone ->
            acc && msgs && initDone
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _latestMessages = MutableStateFlow<List<EmailPreview>>(emptyList())

    /** Latest emitted inbox/folder messages so [MessageListPage] renders without a blank first frame. */
    val latestMessages: StateFlow<List<EmailPreview>> = _latestMessages

    private val _selectedAccountEmail = MutableStateFlow<String?>(savedStateHandle[KEY_SELECTED_ACCOUNT])
    val selectedAccountEmail: StateFlow<String?> = _selectedAccountEmail

    private val _accounts = MutableStateFlow<List<EmailAccount>>(emptyList())

    // If the database will not open on this device (#939: SQLCipher
    // passphrase / Keystore / migration failure in the shared Room layer),
    // the accounts flow degrades to "no accounts" — the Add Account gate —
    // instead of escaping viewModelScope and crashing the process.
    val accounts: StateFlow<List<EmailAccount>> = _accounts

    private fun resolveInitialAccountFrom(list: List<EmailAccount>) {
        synchronized(selectionLock) {
            if (hasResolvedInitialAccount) return
            hasResolvedInitialAccount = true
            list.firstOrNull()?.let { first ->
                _selectedAccountEmail.value = first.email
            }
        }
        _hasInitializedAccount.value = true
    }

    private fun markInitialAccountUnavailable() {
        synchronized(selectionLock) {
            hasResolvedInitialAccount = true
        }
        _hasInitializedAccount.value = true
    }

    /** Active sync state — drives the linear progress bar at the top of the inbox. */
    val isSyncing: StateFlow<Boolean> = EmailSyncState.isSyncing
    val syncProgress: StateFlow<Float> = EmailSyncState.progress

    private val _hasLoadedOutbox = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Flips true once the outbox DAO emits at least once; the list starts empty. */
    val hasLoadedOutbox: kotlinx.coroutines.flow.StateFlow<Boolean> = _hasLoadedOutbox

    private val _hasLoadedDrafts = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Flips true once the drafts DAO emits at least once; the list starts empty. */
    val hasLoadedDrafts: kotlinx.coroutines.flow.StateFlow<Boolean> = _hasLoadedDrafts

    val outbox: Flow<List<OutboxEntry>> = dbFlowOrEmpty("Outbox") { outboxDao.getOutboxFlow() }
        .onEach { _hasLoadedOutbox.value = true }
        .catch { failure ->
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            Log.status("EmailViewModel", "Outbox unavailable; database failed to open", failure)
            _hasLoadedOutbox.value = true
            emit(emptyList())
        }
    val drafts: Flow<List<com.vayunmathur.email.data.DraftEntry>> =
        dbFlowOrEmpty("Drafts") { outboxDao.getDraftsFlow() }
            .onEach { _hasLoadedDrafts.value = true }
            .catch { failure ->
                if (failure is kotlinx.coroutines.CancellationException) throw failure
                Log.status("EmailViewModel", "Drafts unavailable; database failed to open", failure)
                _hasLoadedDrafts.value = true
                emit(emptyList())
            }

    /** Block a sender (matched by email address) so their mail is hidden from the inbox. */
    override fun blockSender(from: String) {
        val address = extractEmailAddress(from)
        if (address.isBlank()) return
        viewModelScope.launch {
            val sender = com.vayunmathur.email.data.BlockedSender(address.lowercase())
            accountsDao.insertBlockedSender(sender)
        }
    }

    fun unblockSender(address: String) {
        viewModelScope.launch { accountsDao.deleteBlockedSender(address) }
    }

    val aiSummary: StateFlow<String?> = aiSummaryHelper.summary
    val aiSummaryLoading: StateFlow<Boolean> = aiSummaryHelper.loading
    
    val selectedAccount = _selectedAccountEmail.flatMapLatest { email ->
        if (email == null) flowOf(null)
        else accounts.map { list -> list.find { it.email == email } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val folders = _selectedAccountEmail.flatMapLatest { email ->
        if (email == null) {
            flowOf(emptyList())
        } else {
            dbFlowOrEmpty("Folders") { accountsDao.getFoldersFlow(email) }
                .catch { failure ->
                    if (failure is CancellationException) throw failure
                    Log.status("EmailViewModel", "Folders unavailable; database failed to open", failure)
                    emit(emptyList())
                }
        }
    }

    private val _selectedFolderName = MutableStateFlow(savedStateHandle[KEY_SELECTED_FOLDER] ?: "INBOX")
    val selectedFolderName: StateFlow<String> = _selectedFolderName

    private val _searchQuery = MutableStateFlow(savedStateHandle[KEY_SEARCH_QUERY] ?: "")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _selectedMessageUids = MutableStateFlow<Set<Long>>(emptySet())
    val selectedMessageUids: StateFlow<Set<Long>> = _selectedMessageUids

    // 200ms search debounce: a keystroke burst re-queries Room once, not once
    // per character. Blank (initial / cleared) bypasses the delay so the inbox
    // and a cleared search come back instantly.
    @OptIn(FlowPreview::class)
    private val messagesRaw: Flow<List<EmailPreview>> = combine(
        _hasInitializedAccount.filter { it },
        _selectedAccountEmail,
        _selectedFolderName,
        _searchQuery.debounce { query -> if (query.isEmpty()) 0L else SEARCH_DEBOUNCE_MS },
    ) { _, email, folder, query ->
        Triple(email, folder, query)
    }.distinctUntilChanged().flatMapLatest { (email, folder, query) ->
        val now = System.currentTimeMillis()
        dbFlowOrEmpty("Messages") {
            if (email == null) {
                // Unified Inbox
                if (query.isEmpty()) queriesDao.getUnifiedMessagesPreviewFlow("INBOX", now)
                else queriesDao.searchUnifiedMessagesPreviewFlow("INBOX", query, now)
            } else {
                if (query.isEmpty()) {
                    queriesDao.getMessagesPreviewFlow(email, folder, now)
                } else {
                    queriesDao.searchMessagesPreviewFlow(email, folder, query, now)
                }
            }
        }
    }

    val blockedSenders: Flow<List<com.vayunmathur.email.data.BlockedSender>> =
        dbFlowOrEmpty("Blocked senders") { accountsDao.getBlockedSendersFlow() }
            .catch { failure ->
                if (failure is CancellationException) throw failure
                Log.status("EmailViewModel", "Blocked senders unavailable; database failed to open", failure)
                emit(emptyList())
            }

    // Hide messages from blocked senders (matched by email address substring).
    val messages: Flow<List<EmailPreview>> = combine(messagesRaw, blockedSenders) { msgs, blocked ->
        val addrs = blocked.map { it.address.lowercase() }
        if (addrs.isEmpty()) msgs
        else msgs.filter { m -> addrs.none { m.from.lowercase().contains(it) } }
    }
        .onEach { list ->
            _latestMessages.value = list
            _hasLoadedMessages.value = true
        }
        .catch { failure ->
            if (failure is CancellationException) throw failure
            Log.status("EmailViewModel", "Messages unavailable; database failed to open", failure)
            _hasLoadedMessages.value = true
            emit(emptyList())
        }

    init {
        // Single-pass startup: collect the reactive accounts flow once on IO
        // and derive the initial account selection from its first emission
        // (preserving any selection restored via SavedStateHandle, including
        // null for Unified Inbox). Updates _accounts before flipping loaded
        // flags so MainContent never flashes the Add Account gate on a loaded
        // non-empty account list.
        viewModelScope.launch {
            dbFlowOrEmpty(
                "Accounts",
                onBuildFailure = {
                    _accounts.value = emptyList()
                    markInitialAccountUnavailable()
                    _hasLoadedAccounts.value = true
                },
            ) {
                accountsDao.getAccountsFlow()
            }
                .onEach { list ->
                    _accounts.value = list
                    resolveInitialAccountFrom(list)
                    _hasLoadedAccounts.value = true
                }
                .catch { failure ->
                    if (failure is CancellationException) throw failure
                    Log.status("EmailViewModel", "Accounts unavailable; database failed to open", failure)
                    _accounts.value = emptyList()
                    markInitialAccountUnavailable()
                    _hasLoadedAccounts.value = true
                    emit(emptyList())
                }
                .flowOn(Dispatchers.IO)
                .collect {
                    if (!savedStateHandle.contains(KEY_SELECTED_ACCOUNT)) {
                        _selectedAccountEmail.value?.let { email ->
                            savedStateHandle[KEY_SELECTED_ACCOUNT] = email
                        }
                    }
                }
        }
    }

    fun selectAccount(email: String) {
        val resolved = if (email.isEmpty()) null else email
        synchronized(selectionLock) {
            hasResolvedInitialAccount = true
            _selectedAccountEmail.value = resolved
        }
        _hasInitializedAccount.value = true
        _selectedFolderName.value = "INBOX"
        _searchQuery.value = ""
        savedStateHandle[KEY_SELECTED_ACCOUNT] = resolved
        savedStateHandle[KEY_SELECTED_FOLDER] = "INBOX"
        savedStateHandle[KEY_SEARCH_QUERY] = ""
    }

    /** Persist the per-account signature appended to outgoing messages. */
    fun setSignature(email: String, signature: String) {
        viewModelScope.launch {
            accountsDao.setSignature(email, signature)
        }
    }

    fun setAllowInsecureCertificates(email: String, allow: Boolean) {
        viewModelScope.launch {
            accountsDao.setAllowInsecureCertificates(email, allow)
        }
    }

    /**
     * Re-authenticates a restored account: seals the freshly entered app
     * password with this device's Keystore key and stores it on the
     * existing account row (server config, folders and signature are
     * preserved), then restarts sync and IDLE for it.
     */
    fun reauthAccount(email: String, password: String, onResult: (Boolean) -> Unit = {}) {
        if (password.isBlank()) {
            onResult(false)
            return
        }
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) {
                try {
                    val account = accountsDao.getAccountByEmail(email) ?: return@withContext false
                    val (cipher, iv) = com.vayunmathur.email.data.CredentialCrypto.encrypt(password)
                    accountsDao.insertAccount(
                        account.copy(
                            authType = "password",
                            passwordEncrypted = cipher,
                            passwordIv = iv,
                        ),
                    )
                    EmailSyncWorker.runOneOffSync(appContext)
                    com.vayunmathur.email.data.ImapIdleService.start(appContext)
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (ignored: Exception) {
                    Log.status("EmailViewModel", "Could not store password for $email", ignored)
                    false
                }
            }
            onResult(saved)
        }
    }

    fun selectFolder(folderName: String) {
        _selectedFolderName.value = folderName
        _searchQuery.value = ""
        savedStateHandle[KEY_SELECTED_FOLDER] = folderName
        savedStateHandle[KEY_SEARCH_QUERY] = ""
    }

    override fun setSearchQuery(query: String) {
        _searchQuery.value = query
        savedStateHandle[KEY_SEARCH_QUERY] = query
        if (query.isEmpty()) {
            aiSummaryHelper.clear()
        }
    }

    override fun requestAiSummary(messages: List<EmailPreview>) {
        aiSummaryHelper.request(messages)
    }

    override fun toggleMessageSelection(uid: Long) {
        _selectedMessageUids.update { if (uid in it) it - uid else it + uid }
    }

    override fun clearSelection() {
        _selectedMessageUids.value = emptySet()
    }

    /**
     * Delete a message: remove locally (with a tombstone so sync won't re-add
     * it) and expunge it on the IMAP server.
     */
    override fun deleteMessage(accountEmail: String, folderName: String, uid: Long) {
        viewModelScope.launch {
            messagesDao.deleteMessageRow(accountEmail, folderName, uid, tombstone = true)
            val account = accountsDao.getAccountByEmail(accountEmail) ?: return@launch
            try {
                emailManager.deleteMessage(
                    server = account.imapServer(),
                    user = account.loginUser(),
                    auth = account.resolveAuth(appContext),
                    folderName = folderName,
                    uid = uid,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status("EmailViewModel", "Failed to delete message on server: ${ignored.message}", ignored)
            }
        }
    }

    /** Snooze a message: hide from the inbox until [until] (epoch millis), then resurface. */
    override fun snoozeMessage(accountEmail: String, folderName: String, uid: Long, until: Long) {
        viewModelScope.launch {
            messagesDao.setSnooze(accountEmail, folderName, uid, until)
            com.vayunmathur.email.data.SnoozeWorker.scheduleNext(getApplication(), until)
        }
    }

    override fun markAsRead(accountEmail: String, folderName: String, uid: Long, isRead: Boolean) {
        viewModelScope.launch {
            messagesDao.updateReadStatus(accountEmail, folderName, uid, isRead)
            // Sync read status to IMAP server
            val account = accountsDao.getAccountByEmail(accountEmail) ?: return@launch
            try {
                emailManager.setSeenFlag(
                    server = account.imapServer(),
                    user = account.loginUser(),
                    auth = account.resolveAuth(appContext),
                    folderName = folderName,
                    uid = uid,
                    seen = isRead,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status("EmailViewModel", "Failed to sync read status to server: ${ignored.message}", ignored)
            }
        }
    }

    override fun bulkMarkAsRead(accountEmail: String, uids: List<Long>, isRead: Boolean) {
        // Capture the displayed folder once so the local flip and the server
        // STORE below always target the same folder, even if the user
        // navigates away while the coroutine is in flight.
        val folderName = _selectedFolderName.value
        viewModelScope.launch {
            messagesDao.updateBulkReadStatus(accountEmail, folderName, uids, isRead)
            clearSelection()
            // Push to the server like the single-message path does. Without
            // this the next read-status pull (sync worker / IDLE) overwrote
            // the local flip with the server's stale \Seen flag, so bulk
            // mark-as-read silently reverted. Selection originates from the
            // currently displayed folder (INBOX for the unified view).
            val account = accountsDao.getAccountByEmail(accountEmail) ?: return@launch
            try {
                emailManager.setSeenFlagSet(
                    server = account.imapServer(),
                    user = account.loginUser(),
                    auth = account.resolveAuth(appContext),
                    folderName = folderName,
                    uids = uids,
                    seen = isRead,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status("EmailViewModel", "Failed to sync bulk read status to server: ${ignored.message}", ignored)
            }
        }
    }

    override fun refresh(context: android.content.Context) {
        EmailSyncWorker.runOneOffSync(context)
    }

    suspend fun getMessage(accountEmail: String, folderName: String, uid: Long): EmailMessage? {
        return messagesDao.getMessage(accountEmail, folderName, uid)
    }

    fun getThread(accountEmail: String, threadId: String): Flow<List<EmailMessage>> {
        return messagesDao.getThreadFlow(accountEmail, threadId)
    }

    override suspend fun getAttachments(accountEmail: String, messageId: Long): List<Attachment> {
        return messagesDao.getAttachments(accountEmail, messageId)
    }

    fun logout(context: android.content.Context) {
        val currentEmail = _selectedAccountEmail.value ?: return
        viewModelScope.launch {
            accountsDao.getAccounts().find { it.email == currentEmail }?.let { account ->
                accountsDao.deleteAccount(account)
                accountsDao.clearFolders(currentEmail)
                messagesDao.clearMessages(currentEmail)
            }
            val remaining = accountsDao.getAccounts()
            val nextEmail = remaining.firstOrNull()?.email
            synchronized(selectionLock) {
                hasResolvedInitialAccount = true
                _selectedAccountEmail.value = nextEmail
            }
            savedStateHandle[KEY_SELECTED_ACCOUNT] = nextEmail
            if (remaining.isEmpty()) {
                EmailSyncWorker.cancelSync(context)
                com.vayunmathur.email.data.ImapIdleService.stop(context)
            }
        }
    }

    /**
     * Lazy-load the body + attachments for a single message. Called by
     * MessageItem when a stored row has `body == null` (the sync only fetches
     * headers — bodies are downloaded on first open). Updates the row in the
     * DB; the Flow-based UI will recompose automatically.
     * Also extracts inline CID images to cache/cid/<uid>/ for viewer rendering.
     */
    override fun fetchBodyIfNeeded(message: EmailMessage) {
        if (message.body != null) return
        viewModelScope.launch {
            val account = accountsDao.getAccountByEmail(message.accountEmail) ?: return@launch
            try {
                // We need raw mime to extract CID files
                val ctx = getApplication<Application>()
                val full = emailManager.fetchFullForBody(
                    context = ctx,
                    server = account.imapServer(),
                    user = account.loginUser(),
                    auth = account.resolveAuth(appContext),
                    folderName = message.folderName,
                    uid = message.id,
                    accountEmail = message.accountEmail,
                )
                val (body, isHtml, attachments) = full.contentTriple
                if (body != null || attachments.isNotEmpty()) {
                    // Re-read after the IMAP round-trip so concurrent read-state,
                    // snooze, or delete updates are never overwritten or resurrected.
                    val latest = messagesDao.getMessage(message.accountEmail, message.folderName, message.id)
                        ?: return@launch
                    val updated = latest.copy(
                        body = body,
                        isHtml = isHtml,
                        hasAttachments = attachments.isNotEmpty(),
                    )
                    messagesDao.insertMessages(listOf(updated))
                    if (attachments.isNotEmpty()) messagesDao.insertAttachments(attachments)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status("EmailViewModel", "fetchBodyIfNeeded for ${message.id} failed: ${ignored.message}", ignored)
                AppMessages.show(
                    appContext.getString(
                        com.vayunmathur.email.R.string.failed,
                        ignored.message ?: ignored.javaClass.simpleName,
                    ),
                )
            }
        }
    }

    /** CID map loader for an already-fetched message: extracts inline files to cache. */
    override suspend fun loadCidMap(
        context: android.content.Context,
        message: EmailMessage,
    ): Map<String, java.io.File> {
        return try {
            val account = accountsDao.getAccountByEmail(message.accountEmail) ?: return emptyMap()
            val auth = account.resolveAuth(appContext)
            emailManager.fetchCidMap(
                context = context,
                server = account.imapServer(),
                user = account.loginUser(),
                auth = auth,
                folderName = message.folderName,
                uid = message.id,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            Log.status("EmailViewModel", "loadCidMap failed: ${ignored.message}", ignored)
            emptyMap()
        }
    }

    /**
     * Perform an RFC 8058 one-click unsubscribe: an HTTPS POST to [url] with the
     * body `List-Unsubscribe=One-Click`. Runs off the main thread and reports
     * success (a 2xx response) via [onResult] on the main thread.
     */
    override fun oneClickUnsubscribe(url: String, onResult: (Boolean) -> Unit) {
        if (!EmailIntentContract.isSafeHttpUrl(url, requireHttps = true, allowLoopbackHttp = true)) {
            Log.status("EmailViewModel", "Rejected non-HTTPS one-click unsubscribe URL")
            onResult(false)
            return
        }
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val connection = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 15_000
                        readTimeout = 15_000
                        setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    }
                    try {
                        connection.outputStream.use { it.write("List-Unsubscribe=One-Click".toByteArray()) }
                        connection.responseCode in 200..299
                    } finally {
                        connection.disconnect()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (ignored: Exception) {
                    Log.status("EmailViewModel", "one-click unsubscribe failed: ${ignored.message}", ignored)
                    false
                }
            }
            onResult(ok)
        }
    }

    override fun downloadAttachment(
        attachment: Attachment,
        onSuccess: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        viewModelScope.launch {
            val account = accountsDao.getAccountByEmail(attachment.accountEmail)
                ?: selectedAccount.value
                ?: run {
                    onError("No account found for ${attachment.accountEmail}")
                    return@launch
                }
            try {
                val path = emailManager.downloadAttachment(
                    context = getApplication(),
                    server = account.imapServer(),
                    user = account.loginUser(),
                    auth = account.resolveAuth(appContext),
                    folderName = attachment.folderName,
                    uid = attachment.messageId,
                    partId = attachment.partId,
                    fileName = attachment.fileName,
                    mimeType = attachment.mimeType
                )
                messagesDao.updateAttachmentLocalUri(account.email, attachment.messageId, attachment.partId, path)
                onSuccess(path)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                onError(ignored.message ?: "Unknown error")
            }
        }
    }

    /**
     * Export a single email as a .eml file to a SAF [targetUri] (from CreateDocument).
     * Streams the raw RFC822 bytes directly to avoid OOM on large messages.
     */
    override fun exportEml(
        accountEmail: String,
        folderName: String,
        uid: Long,
        targetUri: Uri,
        onResult: (Boolean, String?) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val account = accountsDao.getAccountByEmail(accountEmail)
                    ?: run {
                        withContext(Dispatchers.Main) { onResult(false, "Account not found") }
                        return@launch
                    }
                val server = account.imapServer()
                val user = account.loginUser()
                val auth = account.resolveAuth(appContext)
                val ctx = getApplication<Application>()
                ctx.contentResolver.openOutputStream(targetUri)?.use { out ->
                    emailManager.fetchRawMessageTo(server, user, auth, folderName, uid, out)
                } ?: run {
                    withContext(Dispatchers.Main) { onResult(false, "Could not open destination") }
                    return@launch
                }
                withContext(Dispatchers.Main) { onResult(true, null) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                Log.status("EmailViewModel", "exportEml failed", ignored)
                withContext(Dispatchers.Main) { onResult(false, ignored.message ?: ignored.javaClass.simpleName) }
            }
        }
    }
}

private const val SEARCH_DEBOUNCE_MS = 200L
private const val KEY_SELECTED_ACCOUNT = "selected_account_email"
private const val KEY_SELECTED_FOLDER = "selected_folder_name"
private const val KEY_SEARCH_QUERY = "search_query"

/** Extract the bare email address from a "Name <addr@x>" header, or "" if none. */
private fun extractEmailAddress(from: String): String {
    val trimmed = from.trim()
    if (trimmed.isEmpty()) return ""
    val angleMatch = Regex("""<([^>]+@[^>]+)>""").find(trimmed)
    if (angleMatch != null) {
        val addr = angleMatch.groupValues[1].trim()
        if (addr.contains("@")) return addr
    }
    // Try bare address token
    val tokens = trimmed.split(Regex("[\\s,;<>]+"))
    for (t in tokens) {
        if (t.contains("@") && t.contains(".")) return t.trim().trim('"', '\'', '<', '>')
    }
    // Fallback: contains @ anywhere
    if (trimmed.contains("@")) {
        val maybe = trimmed.substringAfterLast(' ').trim()
        if (maybe.contains("@")) return maybe.trim('<', '>', '"', '\'')
    }
    return ""
}
