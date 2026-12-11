package com.vayunmathur.library.image

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.vayunmathur.library.image.decoders.BitmapDecoder
import com.vayunmathur.library.image.decoders.SvgDecoder
import com.vayunmathur.library.image.decoders.VideoFrameDecoder
import com.vayunmathur.library.image.fetchers.AssetFetcher
import com.vayunmathur.library.image.fetchers.BitmapFetcher
import com.vayunmathur.library.image.fetchers.ByteArrayFetcher
import com.vayunmathur.library.image.fetchers.ContentResolverFetcher
import com.vayunmathur.library.image.fetchers.FetchResult
import com.vayunmathur.library.image.fetchers.Fetcher
import com.vayunmathur.library.image.fetchers.FileFetcher
import com.vayunmathur.library.image.util.sha256
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Replacement for `coil.ImageLoader`. Uses:
 * - [MemoryCache] (LruCache<String, Bitmap>)
 * - [DiskCache] (file LRU raw bytes)
 * - Fetcher registry (http/content/file/asset/bytearray/bitmap)
 * - Decoders: SVG via internal Android stdlib renderer (Canvas/Path), Video via
 *   MediaMetadataRetriever, Bitmap via BitmapFactory/ImageDecoder
 */
class ImageLoader private constructor(
    private val appContext: Context,
    val memoryCache: MemoryCache?,
    val diskCache: DiskCache?,
    private val fetchers: List<Fetcher>,
    private val respectCacheHeaders: Boolean = false,
) {

    /** Owns in-flight work so it outlives any one caller's cancellation. */
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /**
     * Requests currently being fetched/decoded, keyed by cache key.
     *
     * A grid scrolling past several tiles of the same image used to fetch and decode
     * it once per tile; now the first request does the work and the rest await it.
     */
    private val inFlight = mutableMapOf<String, Deferred<ImageResult>>()

    /** Process-wide default ImageLoader access. */
    companion object {
        private const val TAG = "ImageLoader"

        @Volatile
        private var singleton: ImageLoader? = null

        fun get(context: Context): ImageLoader {
            return singleton ?: synchronized(this) {
                singleton ?: Builder(context.applicationContext).build().also { singleton = it }
            }
        }

        /**
         * Replaces the process-wide default, e.g. with a loader that has a
         * remote source registered (see [Builder.remote]). Public so network
         * apps can opt into HTTP(S) image loading; offline apps never call it
         * and keep the local-only default (#884).
         */
        fun setDefault(loader: ImageLoader) {
            singleton = loader
        }

        private fun safeDebug(message: String, tr: Throwable? = null) {
            runCatching { Log.debug(TAG, message, tr) }
        }
    }

    /** Cancels in-flight image loading work owned by this loader instance. */
    fun shutdown() {
        scope.cancel()
        synchronized(inFlight) { inFlight.clear() }
    }

    private fun dataKey(request: ImageRequest): String = when (val d = request.data) {
        null -> "null"
        is String -> d
        // Hash the whole payload: sampling only a prefix collides for real
        // images, whose headers are byte-identical (PNG signature + IHDR,
        // JPEG SOI/quant tables, "<svg xmlns=\"http" …) and whose encoded
        // lengths routinely match, so a second image was served the first
        // image's memory/disk entry under the shared key.
        is ByteArray -> "bytes_${d.size}_${d.sha256()}"
        is Bitmap -> "bitmap_${d.width}x${d.height}_${d.hashCode()}"
        else -> d.toString()
    }

    private fun computeCacheKey(request: ImageRequest): String {
        val sizeKey = request.size?.let { "${it.width}x${it.height}" } ?: "orig"
        val transKey = request.transformations.joinToString("|") { it.cacheKey }
        val videoKey = request.videoFrameMillis?.let { "vf_$it" } ?: ""
        // An explicit key names the *data*; size and transformations still have to be
        // folded in. Returning a caller's key verbatim meant every caller was
        // responsible for encoding its own size, and a caller that didn't (a 256 px
        // thumbnail key that says nothing about 256) collided by name with a request
        // for the same image at a different size and was served the wrong bitmap.
        val base = request.memoryCacheKey ?: request.diskCacheKey ?: dataKey(request)
        return "$base|$sizeKey|$transKey|$videoKey"
    }

    /**
     * True for data already sitting on this device's storage.
     *
     * The disk cache exists to avoid re-downloading; for a local file it only
     * duplicated the user's own photo library into `cacheDir` (at up to 5% of device
     * storage) to avoid reopening a file that is already there and cheap to reopen.
     */
    private fun isLocalData(data: Any?): Boolean = when (data) {
        is File -> true
        is Uri -> data.scheme.let { it == "content" || it == "file" || it == null }
        is String -> data.startsWith("content://") || data.startsWith("file://") || data.startsWith("/")
        else -> false
    }

    /**
     * Memory-cache lookup with no dispatch and no IO.
     *
     * [execute] is a suspend function that hops to [Dispatchers.IO] before it can
     * even check the memory cache, so a cached bitmap was never available in time
     * for the first frame. Callers on the main thread can use this to paint
     * immediately on a hit (see `AsyncImage`).
     */
    fun peekMemoryCache(request: ImageRequest): Bitmap? {
        if (request.data is Bitmap) return null
        return try {
            memoryCache?.get(computeCacheKey(request))?.takeIf { !it.isRecycled }
        } catch (expected: Exception) {
            safeDebug("Memory cache peek failed", expected)
            null
        }
    }

    suspend fun execute(request: ImageRequest): ImageResult {
        // A Bitmap request has nothing to fetch or cache; transform and return it.
        // Still dispatched, because a transformation allocates and draws a bitmap and
        // the caller is usually on the main thread.
        if (request.data is Bitmap) {
            val bmp = request.data
            return withContext(Dispatchers.IO) {
                val transformed = applyTransformations(bmp, request)
                ImageResult.Success(
                    transformed,
                    isFromMemory = false,
                    dataSource = ImageResult.DataSource.MEMORY,
                )
            }
        }

        val cacheKey = computeCacheKey(request)
        peekMemoryCache(request)?.let {
            return ImageResult.Success(
                it,
                isFromMemory = true,
                dataSource = ImageResult.DataSource.MEMORY,
            )
        }

        val deferred = synchronized(inFlight) {
            // `isCompleted`, not `isActive`: a CoroutineStart.LAZY Deferred sits in the
            // NEW state where isActive is false, so testing isActive would reject the
            // entry during exactly the window between registration and start() and let
            // a second caller duplicate the work.
            val existing = inFlight[cacheKey]?.takeIf { !it.isCompleted }
            if (existing != null) {
                existing
            } else {
                // LAZY so the entry is registered (and its cleanup hooked up) before
                // the work can start and try to remove itself.
                val started = scope.async(start = CoroutineStart.LAZY) { load(request, cacheKey) }
                inFlight[cacheKey] = started
                started.invokeOnCompletion {
                    synchronized(inFlight) {
                        // Only if still ours; a later request may have replaced it.
                        if (inFlight[cacheKey] === started) inFlight.remove(cacheKey)
                    }
                }
                started
            }
        }
        deferred.start()
        return deferred.await()
    }

    private suspend fun load(request: ImageRequest, cacheKey: String): ImageResult =
        withContext(Dispatchers.IO) {
            val scope = LoadScope(
                request = request,
                cacheKey = cacheKey,
                context = request.context ?: appContext,
                diskKey = request.diskCacheKey ?: cacheKey,
                isLocal = isLocalData(request.data),
            )
            // Another coalesced request may have filled the cache while this one waited.
            memoryHit(scope)
                ?: diskHit(scope)
                ?: videoHit(scope)
                ?: resolveFromFetchers(scope)
                ?: decodeFresh(scope)
        }

    private fun memoryHit(scope: LoadScope): ImageResult? {
        val cached = runCatching { memoryCache?.get(scope.cacheKey) }.getOrNull()
            ?.takeIf { !it.isRecycled }
            ?: return null
        return ImageResult.Success(
            cached,
            isFromMemory = true,
            dataSource = ImageResult.DataSource.MEMORY,
        )
    }

    private suspend fun diskHit(scope: LoadScope): ImageResult? {
        val cache = diskCache
        if (cache == null || scope.isLocal) return null
        val diskBytes = try {
            cache.get(scope.diskKey)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            safeDebug("Disk cache lookup failed", expected)
            null
        } ?: return null
        scope.diskBytes = diskBytes
        val decoded = decodeBytes(diskBytes, scope.request) ?: return null
        return bitmapResult(decoded, scope, ImageResult.DataSource.DISK)
    }

    private suspend fun videoHit(scope: LoadScope): ImageResult? {
        if (scope.request.videoFrameMillis == null) return null
        val videoBmp = try {
            VideoFrameDecoder.decode(scope.request, scope.context)
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            safeDebug("Video frame decode failed", expected)
            null
        } ?: return null
        return bitmapResult(videoBmp, scope, ImageResult.DataSource.MEMORY)
    }

    private suspend fun resolveFromFetchers(scope: LoadScope): ImageResult? = try {
        resolveFromFetchersOrNull(scope)
    } catch (e: CancellationException) {
        throw e
    } catch (expected: Exception) {
        ImageResult.Error(expected)
    }

    private suspend fun resolveFromFetchersOrNull(scope: LoadScope): ImageResult? =
        when (val outcome = collectFetchOutcome(scope)) {
            is FetchOutcome.Resolved -> outcome.result
            FetchOutcome.PendingBytes -> null
        }

    private suspend fun collectFetchOutcome(scope: LoadScope): FetchOutcome {
        for (fetcher in fetchers) {
            val result = try {
                fetcher.fetch(scope.request.data, scope.context)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                safeDebug("Fetcher ${fetcher.javaClass.simpleName} failed", expected)
                null
            } ?: continue
            return classifyFetchResult(result, scope)
        }
        return FetchOutcome.PendingBytes
    }

    private suspend fun classifyFetchResult(result: FetchResult, scope: LoadScope): FetchOutcome =
        when (result) {
            is FetchResult.BitmapResult -> FetchOutcome.Resolved(
                bitmapResult(result.bitmap, scope, ImageResult.DataSource.MEMORY),
            )
            is FetchResult.Bytes -> {
                scope.fetchedBytes = result.bytes
                FetchOutcome.PendingBytes
            }
            is FetchResult.Source -> sourceOutcome(result, scope)
        }

    private suspend fun sourceOutcome(result: FetchResult.Source, scope: LoadScope): FetchOutcome {
        // Fast path: decode (and downsample) straight from the file.
        val decodedFromSource = BitmapDecoder.decode(
            result.decoderSource,
            scope.request,
            scope.request.allowHardware,
        )
        if (decodedFromSource != null) {
            return FetchOutcome.Resolved(
                bitmapResult(decodedFromSource, scope, ImageResult.DataSource.DISK),
            )
        }
        // ImageDecoder can't read it (an SVG, or a video whose frame
        // decoder needs the bytes): fall back to the byte path.
        scope.fetchedBytes = runCatching {
            result.openStream()?.use { it.readBytes() }
        }.getOrNull()
        return FetchOutcome.PendingBytes
    }

    private suspend fun decodeFresh(scope: LoadScope): ImageResult {
        val bytes = scope.fetchedBytes ?: scope.diskBytes
            ?: return ImageResult.Error(
                IllegalArgumentException("Unable to fetch data: ${scope.request.data}"),
            )
        val decoded = try {
            decodeBytes(bytes, scope.request)
                ?: scope.request.videoFrameMillis?.let {
                    VideoFrameDecoder.decode(scope.request, scope.context)
                }
        } catch (e: CancellationException) {
            throw e
        } catch (expected: Exception) {
            return ImageResult.Error(expected)
        } ?: return ImageResult.Error(
            IllegalArgumentException("Failed to decode image bytes (${bytes.size} bytes)"),
        )

        val transformed = applyTransformations(decoded, scope.request)
        putMemory(scope.cacheKey, transformed)
        putDisk(scope, bytes)
        return ImageResult.Success(
            transformed,
            isFromMemory = false,
            dataSource = ImageResult.DataSource.NETWORK,
        )
    }

    private suspend fun decodeBytes(bytes: ByteArray, request: ImageRequest): Bitmap? {
        if (SvgDecoder.canDecode(bytes, request.data)) {
            val svgBmp = SvgDecoder.decode(bytes, request)
            if (svgBmp != null) return svgBmp
        }
        return BitmapDecoder.decode(bytes, request, request.allowHardware)
    }

    private suspend fun bitmapResult(
        bitmap: Bitmap,
        scope: LoadScope,
        source: ImageResult.DataSource,
    ): ImageResult {
        val transformed = applyTransformations(bitmap, scope.request)
        putMemory(scope.cacheKey, transformed)
        return ImageResult.Success(
            transformed,
            isFromMemory = false,
            dataSource = source,
        )
    }

    private fun putMemory(cacheKey: String, bitmap: Bitmap) {
        try {
            memoryCache?.put(cacheKey, bitmap)
        } catch (expected: Exception) {
            safeDebug("Memory cache write failed", expected)
        }
    }

    private fun putDisk(scope: LoadScope, bytes: ByteArray) {
        if (diskCache == null || scope.isLocal) return
        try {
            diskCache.put(scope.diskKey, bytes)
        } catch (expected: Exception) {
            safeDebug("Disk cache write failed", expected)
        }
    }

    private suspend fun applyTransformations(bitmap: Bitmap, request: ImageRequest): Bitmap {
        var current = bitmap
        for (t in request.transformations) {
            try {
                current = t.transform(current, request.size ?: Size.Original)
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                safeDebug("Transformation ${t.cacheKey} failed", expected)
            }
        }
        return current
    }

    private class LoadScope(
        val request: ImageRequest,
        val cacheKey: String,
        val context: Context,
        val diskKey: String,
        val isLocal: Boolean,
        var fetchedBytes: ByteArray? = null,
        var diskBytes: ByteArray? = null,
    )

    private sealed interface FetchOutcome {
        data class Resolved(val result: ImageResult) : FetchOutcome
        data object PendingBytes : FetchOutcome
    }

    /**
     * HTTP(S) is deliberately NOT in the defaults: this module is permission-free
     * and offline apps (pdf, music, notes, …) must gain no network permission
     * from it. Network apps opt in per call site via [remote], handing the
     * loader a fetch function they build from `NetworkClient` — so the HTTP
     * transport lives in the app, not in a library-to-library edge (#884).
     */
    class Builder(private val context: Context) {
        private var memoryCacheInstance: MemoryCache? = null
        private var diskCacheInstance: DiskCache? = null
        private var respectCacheHeaders: Boolean = true
        private val extraFetchers: MutableList<Fetcher> = mutableListOf()
        private var remoteFetch: (suspend (data: Any?, context: Context) -> FetchResult?)? = null

        /** Collects extra fetchers registered on the image loader builder. */
        inner class ComponentsBuilder {
            fun add(factory: Any): ComponentsBuilder {
                if (factory is Fetcher) extraFetchers += factory
                return this
            }
        }

        fun components(block: ComponentsBuilder.() -> Unit): Builder {
            val cb = ComponentsBuilder()
            cb.block()
            return this
        }

        fun memoryCache(cache: MemoryCache): Builder {
            memoryCacheInstance = cache
            return this
        }

        fun memoryCache(block: () -> MemoryCache): Builder {
            memoryCacheInstance = block()
            return this
        }

        fun diskCache(cache: DiskCache): Builder {
            diskCacheInstance = cache
            return this
        }

        fun diskCache(block: () -> DiskCache): Builder {
            diskCacheInstance = block()
            return this
        }

        fun respectCacheHeaders(respect: Boolean): Builder {
            respectCacheHeaders = respect
            return this
        }

        fun addFetcher(fetcher: Fetcher): Builder {
            extraFetchers += fetcher
            return this
        }

        /**
         * Opt-in remote (HTTP/S) source for network apps.
         *
         * The function runs inside the fetcher chain like any [Fetcher]: return
         * null for data it does not handle so the local fetchers still apply.
         * The app builds it from `NetworkClient` (it already depends on
         * `:library:network` and declares INTERNET itself), e.g.:
         *
         * ```
         * ImageLoader.Builder(context)
         *     .remote { data, _ -> HttpImageFetcher.fetch(data, transport) }
         *     .build()
         * ```
         *
         * Without it, remote URLs resolve to "Unable to fetch data" instead of
         * silently hitting the network — which is what keeps offline consumers
         * of this module permission-free (#884).
         */
        fun remote(fetch: suspend (data: Any?, context: Context) -> FetchResult?): Builder {
            remoteFetch = fetch
            return this
        }

        fun build(): ImageLoader {
            val mem = memoryCacheInstance ?: MemoryCache.Builder().build()
            val disk = diskCacheInstance ?: try {
                val dir = context.applicationContext.cacheDir.resolve("image_cache")
                DiskCache.Builder().directory(dir).build()
            } catch (expected: Exception) {
                safeDebug("Failed to initialize default disk cache", expected)
                null
            }

            val defaultFetchers = listOf(
                BitmapFetcher(),
                ByteArrayFetcher(),
                FileFetcher(),
                AssetFetcher(),
                ContentResolverFetcher(),
            )
            val remote = remoteFetch?.let {
                object : Fetcher {
                    override suspend fun fetch(data: Any?, context: Context): FetchResult? =
                        it(data, context)
                }
            }
            // Remote first: a remote fetcher returns null for local data, and a
            // local fetcher never claims an http(s) URL, so order between the two
            // groups does not change what resolves — but trying the explicit
            // opt-in before the defaults keeps a network failure (throw) from
            // being masked by a later fetcher's null.
            val allFetchers = listOfNotNull(remote) + extraFetchers + defaultFetchers

            return ImageLoader(
                appContext = context.applicationContext,
                memoryCache = mem,
                diskCache = disk,
                fetchers = allFetchers,
                respectCacheHeaders = respectCacheHeaders,
            )
        }
    }
}
