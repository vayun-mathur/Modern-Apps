package com.vayunmathur.shop.platform

import android.content.Context
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.image.fetchers.HttpImageFetcher
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide warm-up, run off the main thread.
 *
 * [NetworkClient.init] opens and X.509-parses the bundled DER roots — none of which may
 * happen on the main thread or a binder thread. Both the launcher entry point
 * ([com.vayunmathur.shop.MainActivity]) and intent entry points call [start],
 * which is idempotent; anything that needs the network awaits [awaitReady] from a
 * coroutine instead of blocking.
 */
object AppInit {
    private const val TAG = "AppInit"
    private val started = AtomicBoolean(false)
    private val ready = CompletableDeferred<Unit>()
    private val exceptionHandler =
        CoroutineExceptionHandler { _, error ->
            Log.error(TAG, "network warm-up failed: ${error::class.simpleName}")
            ready.complete(Unit)
        }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        // Product photos load over HTTP(S) through the first-party proxy and shared image
        // pipeline; await trust-bundle readiness before fetching so startup images never race init.
        ImageLoader.setDefault(
            ImageLoader
                .Builder(appCtx)
                .remote { data, _ ->
                    awaitReady()
                    HttpImageFetcher.fetch(data, NetworkClient::getBytes)
                }.build(),
        )
        scope.launch {
            try {
                // All shop traffic (search, product, checkout, tracking, proxied images)
                // goes through api.maproj.org, which is covered by FIRST_PARTY pins.
                NetworkClient.init(appCtx, TrustBundle.FIRST_PARTY)
            } catch (e: IOException) {
                Log.status(TAG, "network warm-up failed", e)
            } catch (e: IllegalStateException) {
                Log.status(TAG, "network warm-up failed", e)
            } catch (e: SecurityException) {
                Log.status(TAG, "network warm-up failed", e)
            } finally {
                ready.complete(Unit)
            }
        }
    }

    suspend fun awaitReady() {
        ready.await()
    }
}
