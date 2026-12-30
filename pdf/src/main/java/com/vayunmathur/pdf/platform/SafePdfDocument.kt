package com.vayunmathur.pdf.platform

import com.vayunmathur.pdf.util.PdfNative

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.vayunmathur.library.log.Log
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * A parsed PDF for the "safe" viewer, backed by the native Rust renderer.
 *
 * Opens the [Uri] through a file descriptor handed to
 * [PdfNative.openDocumentFd] (native dups it and streams up to `MAX_PDF_BYTES`
 * into a bounded native buffer; no whole-file copy ever exists in the Kotlin
 * heap), and exposes the [pageCount] plus a per-page
 * [renderPage]. Rendered pages are cached so scrolling back does not re-decode.
 * All native work happens on [Dispatchers.IO]; callers must [close] when done.
 *
 * v2: adds saveCompressed, flattenDocument, extractPage, extractText wrappers and cache
 * invalidation for wire version upgrades.
 */
class SafePdfDocument private constructor(
    internal val documentHandle: Long,
    val pageCount: Int,
    /**
     * Per-page `/PageLabels` display strings cached once on open, or empty when
     * the PDF defines no `/PageLabels` or every label matches physical `"1".."N"`.
     */
    val pageLabels: List<String> = emptyList(),
) {
    // Bounded LRU to avoid OOM. Accounted in BYTES via [pageWeightBytes] — see the note on
    // [MAX_CACHED_BYTES] for why counting only bitmap pixels was blind to the pages that
    // actually cause the OOM. Every add/subtract goes through the one helper, because the
    // original budget-drift bug came from four hand-duplicated copies of the arithmetic.
    private var cachedBytes: Long = 0L
    /**
     * Every page dimension ever decoded, keyed by page index. Deliberately NOT evicted with
     * [cache]: it is two floats per page, and the placeholder shown before a page is decoded
     * needs its true aspect ratio. Sizing an undecoded page as letter-portrait and then
     * resizing it once the real dimensions arrive changes the item's height mid-scroll, which
     * moves everything below it — very visible in a document with a landscape insert, or when
     * scrolling back to a page the LRU has dropped.
     */
    private val pageSizes = java.util.concurrent.ConcurrentHashMap<Int, FloatArray>()

    // Evicting a page must NOT recycle its bitmaps: the same SafePdfPage instance is
    // still referenced by whatever composable is drawing it, and Canvas.drawBitmap
    // throws "Cannot draw recycled bitmaps" from the draw phase. Dropping the last
    // reference is enough — the GC reclaims the pixels.
    private val cache: MutableMap<Int, SafePdfPage> = object : LinkedHashMap<Int, SafePdfPage>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, SafePdfPage>?): Boolean {
            if (size <= MAX_CACHED_PAGES) return false
            eldest?.value?.let { cachedBytes = (cachedBytes - pageWeightBytes(it)).coerceAtLeast(0L) }
            return true
        }
    }

    /**
     * Rough retained size of [page] in bytes. Decoded bitmaps are exact (ARGB_8888, four bytes
     * per pixel); everything else is charged a flat [PRIMITIVE_WEIGHT_BYTES] estimate, which is
     * deliberately an order-of-magnitude figure rather than a measurement — the point is to
     * bound the primitive COUNT, not to predict the heap precisely.
     */
    private fun pageWeightBytes(page: SafePdfPage): Long {
        var bytes = 0L
        for (prim in page.primitives) {
            bytes += PRIMITIVE_WEIGHT_BYTES
            if (prim is PdfPrimitive.Image) {
                val b = prim.bitmap
                if (b != null) bytes += b.width.toLong() * b.height.toLong() * BYTES_PER_PIXEL
            }
        }
        return bytes
    }

    /**
     * Outcome of decoding one page. The viewer needs to tell "not decoded yet" apart from
     * "decode failed permanently": both used to surface as a null page, so a caught Rust panic,
     * a null JNI return and a wire parse failure all rendered as the same indefinite spinner and
     * the whole class of missing-content bugs was invisible in the field.
     */
    sealed interface PageLoad {
        /** Immutable value describing decoded; carries page. */
        data class Decoded(val page: SafePdfPage) : PageLoad
        /** [reason] is a log/diagnostic string, not user-facing copy. */
        data class Failed(val reason: String) : PageLoad
    }

    /**
     * Outcome of one open attempt, classified by the same descriptor open
     * so a failed open never triggers a second read just to ask whether the
     * file was encrypted.
     */
    sealed interface OpenOutcome {
        /** Opened; carries document. */
        data class Opened(val document: SafePdfDocument) : OpenOutcome
        /** Encrypted: a password is needed ([rejected] if one was tried). */
        data class NeedsPassword(val rejected: Boolean) : OpenOutcome
        /** Unopenable; [notPdf] when the bytes lack a PDF header. */
        data class Failed(val notPdf: Boolean) : OpenOutcome
    }

    /** Decode page [index] (0-based), or `null` if the native render fails. */
    suspend fun renderPage(index: Int): SafePdfPage? =
        (renderPageResult(index) as? PageLoad.Decoded)?.page

    /** As [renderPage], but reports WHY a page is absent so the UI can say so. */
    suspend fun renderPageResult(index: Int): PageLoad = withContext(Dispatchers.IO) {
        synchronized(cache) { cache[index] }?.let { return@withContext PageLoad.Decoded(it) }
        // A single unrenderable page must not take down the viewer: the native
        // side throws a RuntimeException on an uncaught panic (see the
        // catch_unwind boundary in jni_bindings.rs), and a corrupt wire buffer
        // could throw during parse. Degrade either to a failed page.
        val rendered = runCatching { PdfNative.renderPage(documentHandle, index) }
            .onFailure { Log.status(TAG, "native renderPage threw for page $index", it) }
        rendered.exceptionOrNull()?.let {
            return@withContext PageLoad.Failed("native renderer failed: ${it.javaClass.simpleName}")
        }
        val bytes = rendered.getOrNull()
        if (bytes == null) {
            Log.status(TAG, "native renderPage returned no data for page $index")
            return@withContext PageLoad.Failed("native renderer returned no data")
        }
        val parsed = runCatching { SafePdfParser.parse(bytes) }
            .onFailure {
                Log.status(TAG, "wire parse failed for page $index (${bytes.size} bytes)", it)
            }
        val page = parsed.getOrNull()
            ?: return@withContext PageLoad.Failed(
                "wire parse failed: ${parsed.exceptionOrNull()?.javaClass?.simpleName}"
            )
        pageSizes[index] = floatArrayOf(page.width, page.height)
        synchronized(cache) {
            cachedBytes += pageWeightBytes(page)
            while (cachedBytes > MAX_CACHED_BYTES && cache.isNotEmpty()) {
                val eldest = cache.entries.iterator().next()
                cache.remove(eldest.key)?.let { evicted ->
                    cachedBytes = (cachedBytes - pageWeightBytes(evicted)).coerceAtLeast(0L)
                }
            }
            // The cache lookup at the top of renderPage is outside this lock, so two
            // coroutines can both miss for the same index and both insert. A replacing put
            // does not call removeEldestEntry, so the displaced page's weight was never
            // subtracted and cachedBytes drifted upward for the rest of the session —
            // permanently over-budget, evicting pages that fit and re-decoding them.
            cache.put(index, page)?.let { displaced ->
                cachedBytes = (cachedBytes - pageWeightBytes(displaced)).coerceAtLeast(0L)
            }
        }
        PageLoad.Decoded(page)
    }

    /**
     * Width/height ratio of page [index] if it has been decoded at least once, else `null`.
     * Lets the viewer lay out a not-yet-decoded page at its real height instead of guessing.
     */
    fun knownAspectRatio(index: Int): Float? =
        pageSizes[index]?.takeIf { it[0] > 0f && it[1] > 0f }?.let { it[0] / it[1] }

    private val closed = AtomicBoolean(false)

    /** Release native resources. Idempotent. */
    fun close() {
        if (!closed.compareAndSet(false, true)) return
        synchronized(cache) {
            cache.clear()
            cachedBytes = 0L
        }
        PdfNative.closeDocument(documentHandle)
    }

    internal fun invalidatePage(index: Int) {
        synchronized(cache) {
            cache.remove(index)?.let {
                cachedBytes = (cachedBytes - pageWeightBytes(it)).coerceAtLeast(0L)
            }
        }
    }

    /**
     * Decode a listing buffer, degrading a malformed one to an empty list.
     *
     * [renderPage] already catches a wire-parse failure because a throw there becomes a null
     * page. These listings had no equivalent: the decoders throw on a truncated or desynced
     * buffer, none of the callers below caught, and every one of them is consumed from a
     * `produceState` in [com.vayunmathur.pdf.ui.SafePdfViewerScreen] — so the exception left
     * the coroutine and took the composition down. An empty overlay is a far better outcome
     * than losing the viewer, and it matches what a null buffer from the native side already
     * produces.
     */
    private fun <T> decodeListing(
        what: String,
        index: Int,
        bytes: ByteArray?,
        decode: (ByteArray) -> List<T>,
    ): List<T> {
        if (bytes == null) return emptyList()
        return runCatching { decode(bytes) }
            .onFailure {
                Log.status(TAG, "$what listing failed to decode for page $index", it)
            }
            .getOrDefault(emptyList())
    }

    /** Annotations on [index] for the editing overlay. */
    suspend fun annotations(index: Int): List<SafeAnnotation> = withContext(Dispatchers.IO) {
        val bytes = PdfNative.listAnnotations(documentHandle, index)
        decodeListing("annotation", index, bytes, SafePdfParser::parseAnnotations)
    }

    /** AcroForm widget fields on [index]. */
    suspend fun formFields(index: Int): List<SafeFormField> = withContext(Dispatchers.IO) {
        val bytes = PdfNative.listFormFields(documentHandle, index)
        decodeListing("form field", index, bytes, SafePdfParser::parseFormFields)
    }

    /** Link annotations on [index]. */
    suspend fun links(index: Int): List<SafeLink> = withContext(Dispatchers.IO) {
        decodeListing("link", index, PdfNative.listLinks(documentHandle, index), SafePdfParser::parseLinks)
    }

    /** Serialize the (possibly edited) document to PDF bytes. */
    suspend fun save(): ByteArray? = withContext(Dispatchers.IO) {
        PdfNative.saveDocument(documentHandle)
    }

    /** Serialize with streams compressed + unused objects pruned - wrapper for saveCompressed native */
    suspend fun saveCompressed(): ByteArray? = withContext(Dispatchers.IO) {
        PdfNative.saveCompressed(documentHandle)
            .also { synchronized(cache) { cache.clear(); cachedBytes = 0L } }
    }

    /** Flatten annotations into page content - wrapper for flattenDocument native */
    suspend fun flattenDocument(): Boolean = withContext(Dispatchers.IO) {
        PdfNative.flattenDocument(documentHandle)
            .also { synchronized(cache) { cache.clear(); cachedBytes = 0L } }
    }

    /** Extract page [index] into standalone one-page PDF bytes */
    suspend fun extractPage(index: Int): ByteArray? = withContext(Dispatchers.IO) {
        PdfNative.extractPage(documentHandle, index)
    }

    /** Extract document's visible text */
    suspend fun extractText(): String? = withContext(Dispatchers.IO) {
        PdfNative.extractText(documentHandle)
    }

    /** Permanently remove content under redaction annotations. */
    suspend fun applyRedactions(): Boolean = withContext(Dispatchers.IO) {
        PdfNative.applyRedactions(documentHandle).also { synchronized(cache) { cache.clear(); cachedBytes = 0L } }
    }

    /** Whether any redaction annotations exist (to show the Apply-redactions action). */
    suspend fun hasRedactions(): Boolean = withContext(Dispatchers.IO) { PdfNative.hasRedactions(documentHandle) }

    /** The document outline (bookmarks), empty if none. */
    suspend fun outline(): List<SafeOutlineItem> = withContext(Dispatchers.IO) {
        decodeListing("outline", -1, PdfNative.listOutline(documentHandle), SafePdfParser::parseOutline)
    }

    /**
     * Full-text search across all pages with case-sensitive toggle (Phase 7).
     * Default case-insensitive for backward compat.
     */
    suspend fun search(
        query: String,
        caseSensitive: Boolean = false,
    ): List<SafeSearchMatch> = withContext(Dispatchers.IO) {
        if (query.isBlank()) emptyList()
        else {
            val bytes = if (caseSensitive) {
                PdfNative.searchDocumentCaseSensitive(documentHandle, query)
            } else {
                PdfNative.searchDocument(documentHandle, query)
            }
            decodeListing("search match", -1, bytes, SafePdfParser::parseSearchMatches)
        }
    }

    /** Case-insensitive full-text search across all pages. */
    suspend fun searchLegacy(query: String): List<SafeSearchMatch> = search(query, false)

    /**
     * Prebuild the search text index so the first query is instant — but
     * only for documents where that is cheap (issue #942). Building the
     * index interprets *every* page and retains a per-glyph span table for
     * the whole book in the native index cache. The reported document is a
     * 940-page pdfTeX book: on a clean host that is ~35 s of interpretation
     * and ~74 MB of span tuples (plus the parsed document) committed at
     * open, before the first page can be useful — and on a phone, with the
     * release profile's `panic = "abort"`, any failure in that eager path
     * kills the process instead of degrading to a failed page. Searching a
     * large document still builds the same index, lazily, on the first
     * query, where the wait belongs to an explicit user action.
     */
    suspend fun prewarmSearch() = withContext(Dispatchers.IO) {
        if (shouldPrewarmSearch(pageCount)) {
            PdfNative.buildSearchIndex(documentHandle)
        }
    }

    /** Serialize this document encrypted with the given passwords, or null. */
    suspend fun saveEncrypted(userPw: String, ownerPw: String): ByteArray? =
        withContext(Dispatchers.IO) { PdfNative.saveEncrypted(documentHandle, userPw, ownerPw) }

    /** Shared constants and helpers for SafePdfDocument. */
    companion object {
        private const val TAG = "SafePdfDocument"

        /**
         * Largest page count whose search index is built eagerly at open
         * (see [prewarmSearch], issue #942). Well above a pamphlet or a
         * paper, well below a book: ~256 pages of dense text is a few
         * seconds of interpretation and a few MB of retained spans.
         */
        internal const val MAX_PREWARM_PAGES = 256

        /** Whether opening a [pageCount]-page document prewarms its search index. */
        internal fun shouldPrewarmSearch(pageCount: Int): Boolean =
            pageCount in 0..MAX_PREWARM_PAGES

        /**
         * Collapse `/PageLabels` to empty when absent or identical to default
         * 1-based physical numbering (`"1".."N"`), so normal PDFs carry no badge churn.
         */
        internal fun normalizePageLabels(raw: List<String>, pageCount: Int): List<String> {
            if (raw.isEmpty() || pageCount <= 0) return emptyList()
            val hasCustom =
                raw.indices.any { i ->
                    val label = raw[i].trim()
                    label.isNotEmpty() && label != (i + 1).toString()
                }
            return if (hasCustom) raw else emptyList()
        }
        private const val MAX_CACHED_PAGES = 12
        /**
         * Rough per-primitive retained cost, in bytes. `FillPath` holds `List<List<Offset>>`
         * and `Offset` boxes inside a List, so a four-point fill is already ~176 bytes once
         * the object, both lists and the boxed points are counted; a short `Text` is similar.
         * An order-of-magnitude estimate, not a measurement.
         */
        private const val PRIMITIVE_WEIGHT_BYTES = 128L
        private const val BYTES_PER_PIXEL = 4L
        /**
         * Aggregate retained budget for [cache], in BYTES.
         *
         * This used to count only decoded-bitmap PIXELS, which was blind in both directions.
         * Bitmaps are four bytes per pixel, so a nominal "64 MP" cap actually permitted ~256 MB
         * — more than the whole heap on most devices, so it never fired. Worse, a vector page
         * contributed ZERO, so a document of dense drawings could hold twelve 300k-primitive
         * pages (~450 MB of Kotlin objects) with the budget reading zero and
         * [MAX_CACHED_PAGES] as the only bound. That is the more likely OOM of the two, and it
         * got three times worse when `MAX_CONTENT_OPS` was raised, making Rust's 300k
         * `MAX_PRIMITIVES` reachable where a page previously topped out near 100k.
         *
         * Evicting a page that is currently on screen is harmless: the composable holds its own
         * reference to the decoded page and `produceState` does not re-run, so eviction costs at
         * most a re-render if that page is requested again. The budget can therefore be tight.
         */
        private const val MAX_CACHED_BYTES = 96L * 1024 * 1024
        /** Chunk size of the spool copy used when no descriptor is available. */
        private const val READ_CHUNK_BYTES = 64 * 1024

        /** Disk-safety ceiling when spooling a descriptor-less stream into cacheDir. */
        private const val MAX_SPOOL_BYTES = 512L * 1024 * 1024

        // Negative results of PdfNative.openDocumentFd (see fdopen.rs).
        private const val FD_NEEDS_PASSWORD = -1L
        private const val FD_NOT_PDF = -3L

        /**
         * A provider (or spool-file) descriptor plus the spool file backing
         * it, if any. The caller owns [pfd] and must [close] it — native
         * dups the descriptor, so closing the original after the call is
         * always safe and never a double-close. Closing also deletes the
         * spool, which is only valid once native has returned (the parsed
         * document owns its objects by then).
         */
        internal class DocumentFd(
            val pfd: ParcelFileDescriptor,
            private val spool: File?,
        ) : java.io.Closeable {
            override fun close() {
                runCatching { pfd.close() }
                spool?.let { runCatching { it.delete() } }
            }
        }

        /**
         * A descriptor for [uri]'s content, or `null` when the content
         * cannot be reached at all.
         *
         * Preferred path: the provider's own descriptor. Where a provider
         * offers none, the stream is spooled to a cache file in
         * [READ_CHUNK_BYTES] chunks — memory stays O(chunk) in Kotlin — and
         * that file's descriptor is used. Native enforces `MAX_PDF_BYTES`
         * (200 MiB) on the bounded read; the fallback cache spool caps disk
         * growth at [MAX_SPOOL_BYTES].
         */
        internal fun acquireDocumentFd(context: Context, uri: Uri): DocumentFd? {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.let { return DocumentFd(it, null) }
            }.onFailure { err ->
                if (err is CancellationException) throw err
            }
            return runCatching {
                spoolStreamToDocumentFd(context, uri)
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Log.status(TAG, "Failed to acquire descriptor for $uri", err)
            }.getOrNull()
        }

        private fun spoolStreamToDocumentFd(context: Context, uri: Uri): DocumentFd? {
            val spool = File.createTempFile("pdf-open-", ".pdf", context.cacheDir)
            var handedOff = false
            try {
                val copied = copyUriToSpool(context, uri, spool)
                if (!copied) return null
                val pfd = ParcelFileDescriptor.open(spool, ParcelFileDescriptor.MODE_READ_ONLY)
                handedOff = true
                return DocumentFd(pfd, spool)
            } finally {
                if (!handedOff) runCatching { spool.delete() }
            }
        }

        private fun copyUriToSpool(context: Context, uri: Uri, spool: File): Boolean =
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(spool).use { out ->
                    val chunk = ByteArray(READ_CHUNK_BYTES)
                    var total = 0L
                    while (true) {
                        val n = input.read(chunk)
                        if (n < 0) break
                        total += n
                        if (total > MAX_SPOOL_BYTES) {
                            Log.status(TAG, "Spool stream exceeded $MAX_SPOOL_BYTES bytes for $uri")
                            return@use false
                        }
                        out.write(chunk, 0, n)
                    }
                    true
                }
            } ?: false

        /**
         * Open [uri] and classify the outcome from that one descriptor open:
         * opened, encrypted (password needed/rejected), or failed. This is
         * the viewer's open path — one bounded native descriptor read, no
         * Kotlin whole-file copy.
         */
        suspend fun openOutcome(
            context: Context,
            uri: Uri,
            password: String? = null,
        ): OpenOutcome = withContext(Dispatchers.IO) {
            if (!PdfNative.isAvailable) return@withContext OpenOutcome.Failed(notPdf = false)
            val acquired = acquireDocumentFd(context, uri)
                ?: return@withContext OpenOutcome.Failed(notPdf = !looksLikePdf(context, uri))
            acquired.use { doc ->
                when (val result = PdfNative.openDocumentFd(doc.pfd, password)) {
                    FD_NEEDS_PASSWORD ->
                        OpenOutcome.NeedsPassword(rejected = password != null)
                    FD_NOT_PDF -> OpenOutcome.Failed(notPdf = true)
                    else ->
                        if (result > 0L) {
                            if (!coroutineContext.isActive) {
                                PdfNative.closeDocument(result)
                                throw CancellationException()
                            }
                            val count = PdfNative.getPageCount(result)
                            val labels =
                                runCatching {
                                    normalizePageLabels(PdfNative.listPageLabels(result), count)
                                }.getOrDefault(emptyList())
                            OpenOutcome.Opened(
                                SafePdfDocument(result, count, labels),
                            )
                        } else {
                            OpenOutcome.Failed(notPdf = false)
                        }
                }
            }
        }

        /**
         * Open [uri] as a safe PDF, or return `null` when the native lib is
         * unavailable, the content can't be reached, or parsing fails.
         * Encrypted PDFs are opened with [password]. Runs off the main thread.
         */
        suspend fun open(context: Context, uri: Uri, password: String? = null): SafePdfDocument? =
            (openOutcome(context, uri, password) as? OpenOutcome.Opened)?.document

        /** Encryption state of [uri]: 0 none, 1 needs password, 2 unsupported. */
        suspend fun passwordState(context: Context, uri: Uri): Int =
            withContext(Dispatchers.IO) {
                if (!PdfNative.isAvailable) return@withContext 0
                val acquired = acquireDocumentFd(context, uri) ?: return@withContext 0
                acquired.use { PdfNative.pdfPasswordStateFd(it.pfd) }
            }

        /**
         * True if [uri] begins like a real PDF — a `%PDF-` header within the first 1024
         * bytes, as the spec requires readers to look for. Used to tell "not a PDF at all"
         * (e.g. a download that returned an HTML error/challenge page saved with a .pdf
         * name) apart from a genuine PDF the parser can't handle, so the error message can
         * be honest. Only the head is read, so it's cheap even for huge inputs.
         */
        suspend fun looksLikePdf(context: Context, uri: Uri): Boolean =
            withContext(Dispatchers.IO) {
                val head = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        val buf = ByteArray(1024)
                        var off = 0
                        while (off < buf.size) {
                            val r = input.read(buf, off, buf.size - off)
                            if (r < 0) break
                            off += r
                        }
                        buf.copyOf(off)
                    }
                }.getOrNull() ?: return@withContext false
                indexOf(head, "%PDF-".toByteArray(Charsets.US_ASCII)) >= 0
            }

        /** First index of [needle] in [haystack], or -1. */
        private fun indexOf(haystack: ByteArray, needle: ByteArray): Int {
            if (needle.isEmpty() || haystack.size < needle.size) return -1
            outer@ for (i in 0..haystack.size - needle.size) {
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                return i
            }
            return -1
        }
    }
}
