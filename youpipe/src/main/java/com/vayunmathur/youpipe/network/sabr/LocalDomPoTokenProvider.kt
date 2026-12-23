package com.vayunmathur.youpipe.network.sabr

import android.content.Context
import com.vayunmathur.library.log.Log
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeSessionPoToken
import org.schabi.newpipe.extractor.services.youtube.YoutubeSessionPoTokenProvider
import org.schabi.newpipe.extractor.services.youtube.sabrng.exception.SabrProtocolException
import java.util.Base64
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicLong

/**
 * Global PO-token minter for the session-based SABR stack.
 *
 * Port of PipePipe's `LocalDomPoTokenProvider` (post-#84 rewrite): a single mint session is
 * bootstrapped from the YouTube home page ([parseYoutubePageAttestationBootstrap]) and every
 * token — per-video content tokens for SABR playback/downloads and the session token for the
 * WEB player fetch — is minted from that one BotGuard session.
 *
 * Tracks a monotonic minter generation (matching PipePipeClient) so concurrent sessions do not
 * double-invalidate a freshly rebuilt minter, automatically recovers if the headless WebView
 * renderer dies or times out mid-mint, and tears down burned identities via [invalidate].
 */
class LocalDomPoTokenProvider(context: Context) : YoutubeSessionPoTokenProvider {
    private data class MintState(
        val bootstrap: YoutubePageAttestationBootstrap,
        val generator: LocalDomPoTokenGenerator,
        val sessionPoToken: ByteArray?,
        val generation: Long,
    )

    private val appContext = context.applicationContext
    private val initializationExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "YoutubePoTokenWarmup").apply { isDaemon = true }
    }
    private val initializationLock = Any()
    private val generationCounter = AtomicLong()
    private val mintedTokenGenerations = object : LinkedHashMap<String, Long>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean =
            size > MAX_TRACKED_TOKENS
    }

    @Volatile
    private var initializationTask: FutureTask<MintState>? = null

    fun warmUp() {
        ensureInitializationTask()
    }

    /** Generation of the minter that produced [token], or null if not recently minted. */
    fun generationOf(token: ByteArray): Long? {
        val key = encodeToken(token)
        return synchronized(mintedTokenGenerations) { mintedTokenGenerations[key] }
    }

    /**
     * Raw PO token bytes for the session-based SABR stack ([SabrNgSession]), minted from the
     * global home-page session for [videoId]. Automatically invalidates and retries once if a
     * previously initialized minter fails (for example after Android reclaims the WebView renderer).
     */
    @JvmOverloads
    fun getPoTokenBytes(
        videoId: String,
        forceRefresh: Boolean = false,
    ): ByteArray? {
        if (forceRefresh) {
            invalidate()
        }
        return mintWithSingleRecovery { state ->
            when (state.bootstrap.binding) {
                YoutubePoTokenBinding.CONTENT -> recordToken(state.generator.mint(videoId), state.generation)
                YoutubePoTokenBinding.SESSION ->
                    recordToken(requireNotNull(state.sessionPoToken).clone(), state.generation)
                YoutubePoTokenBinding.NONE -> throw unsupportedBindingException()
            }
        }
    }

    /**
     * Closes the rejected mint session and re-bootstraps from a fresh home page. Called when
     * the server rejects the attestation identity so the next mint does not come from the
     * burned session. Port of upstream `LocalDomPoTokenProvider.invalidate()`.
     */
    fun invalidate() {
        invalidateMatching(null)
    }

    /** Replaces the minter only if it is still the one of [generation] (matching PipePipeClient). */
    fun invalidate(generation: Long) {
        invalidateMatching(generation)
    }

    private fun invalidateMatching(generation: Long?) {
        val sessionToClose: LocalDomPoTokenGenerator?
        synchronized(initializationLock) {
            val task = initializationTask ?: return
            if (!task.isDone) {
                return
            }
            if (task.isCancelled) {
                initializationTask = null
                return
            }
            val state = try {
                task.get()
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Log.dev(TAG, "Interrupted reading PO token state during invalidate", e)
                return
            } catch (e: ExecutionException) {
                initializationTask = null
                Log.dev(TAG, "Cleared failed PO token state during invalidate", e)
                return
            }
            if (generation != null && state.generation != generation) {
                return
            }
            initializationTask = null
            sessionToClose = state.generator
        }
        sessionToClose?.close()
        Log.status(TAG, "Invalidated rejected PO token minter")
        warmUp()
    }

    override fun getSessionPoToken(
        clientName: String,
        localization: Localization,
        contentCountry: ContentCountry,
        loggedIn: Boolean,
    ): YoutubeSessionPoToken? {
        return mintWithSingleRecovery { state ->
            if (state.bootstrap.binding == YoutubePoTokenBinding.NONE) {
                throw unsupportedBindingException()
            }
            // Token for the WEB player request's serviceIntegrityDimensions, bound to the same
            // BotGuard session as the per-video SABR tokens.
            val rawToken = state.sessionPoToken
                ?: state.generator.mint(state.bootstrap.visitorData)
            recordToken(rawToken, state.generation)
            val encoded = encodeToken(rawToken)
            Log.status(
                TAG,
                "session token ready client=$clientName loggedIn=$loggedIn bytes=${rawToken.size}",
            )
            YoutubeSessionPoToken(
                state.bootstrap.visitorData,
                encoded,
                state.bootstrap.clientVersion,
            )
        }
    }

    private inline fun <T> mintWithSingleRecovery(block: (MintState) -> T): T {
        val firstState = getState()
        return try {
            block(firstState)
        } catch (error: SabrProtocolException) {
            if (firstState.bootstrap.binding == YoutubePoTokenBinding.NONE) {
                throw error
            }
            Log.status(
                TAG,
                "PO token mint failed on gen=${firstState.generation}; rebuilding minter once",
                error,
            )
            invalidate(firstState.generation)
            block(getState())
        }
    }

    private fun recordToken(token: ByteArray, generation: Long): ByteArray {
        val key = encodeToken(token)
        synchronized(mintedTokenGenerations) {
            mintedTokenGenerations[key] = generation
        }
        return token
    }

    private fun encodeToken(token: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(token)

    fun prewarmSessionPoToken() {
        warmUp()
    }

    private fun getState(): MintState {
        while (true) {
            val task = ensureInitializationTask()
            val state = awaitTask(task)
            if (!state.generator.isExpired()) {
                return state
            }
            synchronized(initializationLock) {
                if (initializationTask === task) {
                    initializationTask = null
                    state.generator.close()
                }
            }
        }
    }

    @Throws(SabrProtocolException::class)
    private fun awaitTask(task: FutureTask<MintState>): MintState {
        return try {
            task.get()
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw SabrProtocolException("Global PO token initialization interrupted", error)
        } catch (error: ExecutionException) {
            dropFailedTask(task)
            val cause = error.cause ?: error
            throw SabrProtocolException(
                "Global PO token initialization failed: ${cause.message}",
                cause,
            )
        }
    }

    private fun dropFailedTask(task: FutureTask<MintState>) {
        synchronized(initializationLock) {
            if (initializationTask === task) {
                initializationTask = null
            }
        }
    }

    private fun ensureInitializationTask(): FutureTask<MintState> {
        initializationTask?.let { return it }
        synchronized(initializationLock) {
            initializationTask?.let { return it }
            val task = FutureTask { buildMintState() }
            initializationTask = task
            initializationExecutor.execute(task)
            return task
        }
    }

    @Throws(SabrProtocolException::class)
    private fun buildMintState(): MintState {
        val bootstrap = fetchHomeBootstrap()
        if (bootstrap.binding == YoutubePoTokenBinding.NONE) {
            throw unsupportedBindingException()
        }
        val generator = LocalDomPoTokenGenerator.create(appContext, bootstrap)
        return mintStateOrClose(generator, bootstrap)
    }

    @Throws(SabrProtocolException::class)
    private fun mintStateOrClose(
        generator: LocalDomPoTokenGenerator,
        bootstrap: YoutubePageAttestationBootstrap,
    ): MintState {
        var minted: MintState? = null
        var failure: Exception? = null
        try {
            minted = MintState(
                bootstrap,
                generator,
                mintSessionToken(generator, bootstrap),
                generationCounter.incrementAndGet(),
            )
        } catch (error: IllegalStateException) {
            failure = error
        } catch (error: java.io.IOException) {
            failure = error
        } catch (error: org.schabi.newpipe.extractor.exceptions.ExtractionException) {
            failure = error
        }
        minted?.let { return it }
        generator.close()
        throw checkNotNull(failure) { "Mint state build failed" }
    }

    @Throws(SabrProtocolException::class)
    private fun mintSessionToken(
        generator: LocalDomPoTokenGenerator,
        bootstrap: YoutubePageAttestationBootstrap,
    ): ByteArray? {
        val sessionPoToken =
            if (bootstrap.binding == YoutubePoTokenBinding.SESSION) {
                generator.mint(bootstrap.visitorData)
            } else {
                null
            }
        Log.status(
            TAG,
            "Global PO minter ready client=${bootstrap.clientName} " +
                "version=${bootstrap.clientVersion} " +
                "binding=${bootstrap.binding}",
        )
        return sessionPoToken
    }

    private fun unsupportedBindingException() = SabrProtocolException(
        "YouTube home does not enable a supported PO token binding",
    )

    private fun fetchHomeBootstrap(): YoutubePageAttestationBootstrap {
        val downloader = NewPipe.getDownloader()
        val response = downloader.get(
            YOUTUBE_HOME,
            mapOf(
                "Accept-Language" to listOf("en-US"),
                "Cookie" to listOf(ANONYMOUS_COOKIE),
                "User-Agent" to listOf(SharedWebViewRuntime.getUserAgent(appContext)),
            ),
        )
        if (response.responseCode() != HTTP_OK) {
            throw SabrProtocolException(
                "YouTube home initialization failed: ${response.responseCode()}",
            )
        }
        return parseYoutubePageAttestationBootstrap(response.responseBody())
    }

    /** Shared constants and helpers for LocalDomPoTokenProvider. */
    companion object {
        private const val TAG = "SabrLocalDomPoToken"
        // Mobile WebView UA still receives the WEB home page and its WEB attestation with app=desktop.
        private const val YOUTUBE_HOME = "https://www.youtube.com/?app=desktop&persist_app=1"
        private const val ANONYMOUS_COOKIE = "PREF=hl=en&gl=US&app=desktop"
        private const val HTTP_OK = 200
        private const val MAX_TRACKED_TOKENS = 64

        @Volatile
        private var sharedInstance: LocalDomPoTokenProvider? = null

        @JvmStatic
        fun shared(context: Context): LocalDomPoTokenProvider {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: LocalDomPoTokenProvider(context.applicationContext).also {
                    sharedInstance = it
                }
            }
        }
    }
}
