package com.vayunmathur.share.platform.airdrop

import com.vayunmathur.library.log.Log
import com.vayunmathur.share.domain.airdrop.AirDropMessages
import com.vayunmathur.share.domain.airdrop.BinaryPlist
import com.vayunmathur.share.domain.airdrop.Cpio
import com.vayunmathur.share.domain.airdrop.DvZip
import com.vayunmathur.share.domain.airdrop.Uti
import com.vayunmathur.share.domain.protocol.PendingFile
import com.vayunmathur.share.domain.protocol.ShareState
import com.vayunmathur.share.network.airdrop.AirDropHttp
import com.vayunmathur.share.network.transport.isTerminal
import com.vayunmathur.share.platform.IncomingTransfer
import com.vayunmathur.share.platform.ReceivedFile
import com.vayunmathur.share.platform.ReceivedFileStore
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AirDropReceiver"

/** How long an Ask waits for the user; Mosey's notification shares the 60 s of Quick Share. */
private const val ASK_TIMEOUT_MS = 60_000L

/** Mosey's free-space margin: refuse unless 2.5x the announced size is available (`cdw`). */
private const val SPACE_MARGIN = 2.5

/** Upper bound on extracted files in one AirDrop archive to bound inode/FD DoS. */
private const val MAX_UPLOAD_FILES = 1_000

private const val GZIP_MAGIC_0 = 0x1F
private const val GZIP_MAGIC_1 = 0x8B
private const val COPY_BUFFER = 64 * 1024

// HTTP status codes returned to AirDrop peers.
private const val STATUS_OK = 200
private const val STATUS_BAD_REQUEST = 400
private const val STATUS_UNAUTHORIZED = 401
private const val STATUS_NOT_FOUND = 404
private const val STATUS_INTERNAL_SERVER_ERROR = 500

/** One incoming AirDrop transfer, from the Ask through the Upload. */
class AirDropIncoming internal constructor(
    override val sessionHandle: Long,
    val ask: AirDropMessages.AskRequest,
    val remote: InetAddress,
) : IncomingTransfer {
    internal val decision = CompletableDeferred<Boolean>()
    internal val uploadClaimed = AtomicBoolean(false)

    override val state = MutableStateFlow(ShareState.AwaitingAccept)
    override val pendingFiles: StateFlow<List<PendingFile>> = MutableStateFlow(
        ask.files.filterNot { it.isDirectory }.map {
            PendingFile(
                it.fileName,
                it.fileSize.coerceAtLeast(0),
                Uti.mimeTypeOf(it.fileType) ?: ReceivedFileStore.GENERIC_MIME_TYPE,
            )
        },
    )
    override val receivedFiles = MutableStateFlow<List<ReceivedFile>>(emptyList())
    override val bytesReceived = MutableStateFlow(0L)
    override val expectedTotalBytes: StateFlow<Long> = MutableStateFlow(ask.totalBytes)
    override val error = MutableStateFlow<String?>(null)
    override val displayName: String get() = ask.senderComputerName

    internal fun fail(reason: String) {
        if (state.value == ShareState.Completed || state.value == ShareState.Failed) return
        error.value = reason
        state.value = ShareState.Failed
        decision.complete(false)
    }
}

/**
 * The receiving half of AirDrop: answers `/Discover`, holds `/Ask` until the user decides,
 * and unpacks `/Upload` into [ReceivedFileStore].
 *
 * Transfers surface through [incoming] as [IncomingTransfer]s, so the same notifications that
 * carry Quick Share requests carry these.
 */
class AirDropReceiver(
    private val store: ReceivedFileStore,
    private val localName: () -> String,
    private val freeBytes: () -> Long,
    private val onTransfer: (remote: InetAddress, started: Boolean) -> Unit,
) {
    private val nextHandle = AtomicLong(-1)
    private val sessions = mutableMapOf<Long, AirDropIncoming>()
    private val lock = Any()

    private val _incoming = MutableStateFlow<List<AirDropIncoming>>(emptyList())
    val incoming: StateFlow<List<AirDropIncoming>> = _incoming.asStateFlow()

    fun sessionFor(handle: Long): AirDropIncoming? = synchronized(lock) { sessions[handle] }

    fun accept(handle: Long, accept: Boolean): Int {
        val session = sessionFor(handle) ?: return -1
        if (!accept) session.fail("declined")
        session.decision.complete(accept)
        return 0
    }

    fun cancel(handle: Long) {
        sessionFor(handle)?.fail("cancelled")
    }

    fun retire(handle: Long) {
        synchronized(lock) {
            sessions.remove(handle)
            _incoming.value = sessions.values.toList()
        }
    }

    val hasActiveTransfers: Boolean
        get() = synchronized(lock) { sessions.values.any { !it.state.value.isTerminal } }

    /** Suspend until no incoming AirDrop session is still active. */
    @Suppress("OPT_IN_USAGE")
    suspend fun awaitIdle() {
        incoming
            .flatMapLatest { active ->
                if (active.isEmpty()) flowOf(true)
                else combine(active.map { it.state }) { states -> states.all { it.isTerminal } }
            }
            .first { it }
    }

    suspend fun handle(request: AirDropHttp.Request, remote: InetAddress): AirDropHttp.Response =
        when (request.path) {
            "/Discover" -> discover()
            "/Ask" -> ask(request, remote)
            "/Upload" -> upload(request, remote)
            else -> AirDropHttp.Response(STATUS_NOT_FOUND)
        }

    private fun discover(): AirDropHttp.Response {
        val body = AirDropMessages.DiscoverResponse(
            receiverComputerName = localName(),
            manufacturer = AirDropMessages.MANUFACTURER_GOOGLE,
            mediaCapabilities = AirDropMessages.DEFAULT_MEDIA_CAPABILITIES,
        ).toPlist()
        return plistResponse(body)
    }

    // Broad catch is deliberate: a malformed plist from a peer is a 401, not a crash.
    @Suppress("TooGenericExceptionCaught")
    private fun parseAndValidateAsk(
        request: AirDropHttp.Request,
        remote: InetAddress,
    ): AirDropMessages.AskRequest? {
        val ask = try {
            AirDropMessages.AskRequest.fromPlist(BinaryPlist.decodeDict(request.readBody()))
        } catch (e: Exception) {
            Log.status(TAG, "unreadable Ask from ${remote.hostAddress}", e)
            null
        } ?: return null
        if (ask.items.isNotEmpty() && ask.files.isEmpty()) {
            // Links arrive as Items with no archive; nowhere to stage them yet.
            Log.status(TAG, "declining link-only Ask from ${ask.senderComputerName}")
            return null
        }
        if (freeBytes() < ask.totalBytes * SPACE_MARGIN) {
            Log.status(TAG, "not enough space for ${ask.totalBytes} bytes from ${ask.senderComputerName}")
            return null
        }
        return ask
    }

    private suspend fun ask(
        request: AirDropHttp.Request,
        remote: InetAddress,
    ): AirDropHttp.Response {
        val ask = parseAndValidateAsk(request, remote) ?: return AirDropHttp.Response(STATUS_UNAUTHORIZED)
        val session = AirDropIncoming(nextHandle.getAndDecrement(), ask, remote)
        val registered =
            synchronized(lock) {
                if (sessions.values.any { it.state.value == ShareState.Transferring }) {
                    false
                } else {
                    sessions[session.sessionHandle] = session
                    _incoming.value = sessions.values.toList()
                    true
                }
            }
        if (!registered) return AirDropHttp.Response(STATUS_UNAUTHORIZED)
        Log.status(TAG, "Ask from ${ask.senderComputerName} (${ask.senderModelName}): ${ask.files.size} file(s)")
        val accepted = try {
            withTimeoutOrNull(ASK_TIMEOUT_MS) { session.decision.await() } ?: false
        } catch (e: CancellationException) {
            session.fail("cancelled")
            throw e
        }
        if (!accepted) {
            session.fail("timed out")
            return AirDropHttp.Response(STATUS_UNAUTHORIZED)
        }
        val activated = synchronized(lock) {
            if (sessions.values.any { it.state.value == ShareState.Transferring }) {
                false
            } else {
                session.state.compareAndSet(ShareState.AwaitingAccept, ShareState.Transferring)
            }
        }
        if (!activated) {
            session.fail("transfer busy or cancelled")
            return AirDropHttp.Response(STATUS_UNAUTHORIZED)
        }
        return plistResponse(
            mapOf(
                "ReceiverModelName" to android.os.Build.MODEL,
                "ReceiverComputerName" to localName(),
            ),
        )
    }

    private fun claimTransferSession(
        request: AirDropHttp.Request,
        remote: InetAddress,
    ): AirDropIncoming? {
        val transferId = request.headers["transferid"]
        return synchronized(lock) {
            sessions.values.firstOrNull {
                it.state.value == ShareState.Transferring &&
                    it.remote == remote &&
                    (transferId == null || it.ask.transferId == transferId) &&
                    it.uploadClaimed.compareAndSet(false, true)
            }
        }
    }

    // Broad catch is deliberate: a bad archive fails this transfer and nothing else.
    @Suppress("TooGenericExceptionCaught")
    private fun upload(
        request: AirDropHttp.Request,
        remote: InetAddress,
    ): AirDropHttp.Response {
        val session =
            claimTransferSession(request, remote) ?: run {
                Log.status(TAG, "Upload from ${remote.hostAddress} matches no accepted Ask")
                return AirDropHttp.Response(STATUS_BAD_REQUEST)
            }
        onTransfer(remote, true)
        var written: List<File> = emptyList()
        return try {
            val maxBytes = freeBytes().coerceAtLeast(0L)
            var extractedBytes = 0L
            written = extract(
                contentType = request.headers["content-type"],
                body = request.body,
                isCancelled = { session.state.value == ShareState.Failed },
            ) { delta ->
                extractedBytes += delta
                if (extractedBytes > maxBytes) throw IOException("upload exceeds available storage")
                session.bytesReceived.value += delta
            }
            finalizeUpload(session, written)
        } catch (e: Exception) {
            written.forEach { it.delete() }
            Log.status(TAG, "Upload from ${session.displayName} failed", e)
            session.fail(e.message ?: "upload failed")
            AirDropHttp.Response(STATUS_INTERNAL_SERVER_ERROR)
        } finally {
            onTransfer(remote, false)
        }
    }

    private fun finalizeUpload(
        session: AirDropIncoming,
        written: List<File>,
    ): AirDropHttp.Response {
        if (session.state.value == ShareState.Failed) {
            written.forEach { it.delete() }
            return AirDropHttp.Response(STATUS_INTERNAL_SERVER_ERROR)
        }
        session.receivedFiles.value =
            written.map {
                ReceivedFile(it.name, it.length(), ReceivedFileStore.mimeTypeOf(it), store.contentUri(it))
            }
        if (!session.state.compareAndSet(ShareState.Transferring, ShareState.Completed)) {
            session.receivedFiles.value = emptyList()
            written.forEach { it.delete() }
            return AirDropHttp.Response(STATUS_INTERNAL_SERVER_ERROR)
        }
        Log.status(TAG, "received ${written.size} file(s) from ${session.displayName}")
        return AirDropHttp.Response(STATUS_OK)
    }

    /** Unpacks the body by its declared type, sniffing gzip, which Apple wraps cpio in. */
    private fun extract(
        contentType: String?,
        body: InputStream,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ): List<File> {
        val type = contentType?.substringBefore(';')?.trim()?.lowercase()
        val buffered = BufferedInputStream(body)
        return when (type) {
            AirDropMessages.CONTENT_TYPE_DVZIP -> DvZip.Reader(buffered).use {
                extractCpio(it, isCancelled, onBytes)
            }
            AirDropMessages.CONTENT_TYPE_ZIP -> ZipInputStream(buffered).use {
                extractZip(it, isCancelled, onBytes)
            }
            else -> if (isGzip(buffered)) {
                GZIPInputStream(buffered).use { extractCpio(it, isCancelled, onBytes) }
            } else {
                extractCpio(buffered, isCancelled, onBytes)
            }
        }
    }

    private fun extractCpio(
        input: InputStream,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ): List<File> {
        val reader = Cpio.Reader(input)
        val written = mutableListOf<File>()
        var completed = false
        try {
            while (true) {
                checkNotCancelled(isCancelled)
                val (entry, content) = reader.next() ?: break
                if (entry.isFile) {
                    appendArchiveEntry(written, entry.name, content, isCancelled, onBytes)
                }
            }
            completed = true
        } finally {
            // All-or-nothing: the caller only publishes `written` on success, so an
            // entry completed before a truncated/corrupt tail would otherwise stay
            // staged with no notification able to offer Share/Save for it.
            if (!completed) written.forEach { it.delete() }
        }
        return written
    }

    private fun extractZip(
        zip: ZipInputStream,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ): List<File> {
        val written = mutableListOf<File>()
        var completed = false
        try {
            while (true) {
                checkNotCancelled(isCancelled)
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    appendArchiveEntry(written, entry.name, zip, isCancelled, onBytes)
                }
            }
            completed = true
        } finally {
            // See extractCpio: a failed archive must not strand its earlier entries.
            if (!completed) written.forEach { it.delete() }
        }
        return written
    }

    private fun appendArchiveEntry(
        written: MutableList<File>,
        archiveName: String,
        content: InputStream,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ) {
        val name = AirDropMessages.safeRelativePath(archiveName) ?: return
        if (written.size >= MAX_UPLOAD_FILES) throw IOException("too many files in upload")
        written += writeEntry(name, content, isCancelled, onBytes)
    }

    private fun checkNotCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw IOException("cancelled")
    }

    private fun writeEntry(
        relativePath: String,
        content: InputStream,
        isCancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ): File {
        val file = store.newFile(relativePath)
        var completed = false
        try {
            file.outputStream().use { out ->
                val buf = ByteArray(COPY_BUFFER)
                while (true) {
                    checkNotCancelled(isCancelled)
                    val n = content.read(buf)
                    if (n < 0) break
                    checkNotCancelled(isCancelled)
                    out.write(buf, 0, n)
                    onBytes(n.toLong())
                }
            }
            completed = true
        } finally {
            if (!completed) file.delete()
        }
        return file
    }

    private fun isGzip(input: BufferedInputStream): Boolean {
        input.mark(2)
        val b0 = input.read()
        val b1 = input.read()
        input.reset()
        return b0 == GZIP_MAGIC_0 && b1 == GZIP_MAGIC_1
    }

    private fun plistResponse(body: Map<String, Any?>) = AirDropHttp.Response(
        STATUS_OK,
        mapOf("Content-Type" to AirDropMessages.CONTENT_TYPE_PLIST),
        BinaryPlist.encode(body),
    )
}
