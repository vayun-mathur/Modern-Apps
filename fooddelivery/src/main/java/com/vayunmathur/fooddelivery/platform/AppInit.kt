package com.vayunmathur.fooddelivery.platform

import android.content.Context
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.image.fetchers.HttpImageFetcher
import com.vayunmathur.library.network.NetworkClient
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide image-loader initialization.
 *
 * TLS CA pinning for `api.maproj.org` and `data.maproj.org` is enforced at the Android OS level by
 * `:fooddelivery`'s generated `network_security_config.xml`. Configures [ImageLoader] to fetch
 * first-party proxied images (`api.maproj.org/food/v1/image?u=...`) via [NetworkClient]. Entry
 * points (`MainActivity`, `OrderTrackingService`, and assistant intents) call [start] idempotently.
 */
object AppInit {
    private val started = AtomicBoolean(false)
    private val ready = CompletableDeferred<Unit>()

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        ImageLoader.setDefault(
            ImageLoader
                .Builder(appCtx)
                .remote { data, _ ->
                    HttpImageFetcher.fetch(data, NetworkClient::getBytes)
                }.build(),
        )
        ready.complete(Unit)
    }

    suspend fun awaitReady() {
        ready.await()
    }
}
