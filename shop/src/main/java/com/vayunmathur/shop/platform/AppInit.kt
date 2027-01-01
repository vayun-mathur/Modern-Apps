package com.vayunmathur.shop.platform

import android.content.Context
import com.vayunmathur.library.image.ImageLoader
import com.vayunmathur.library.image.fetchers.HttpImageFetcher
import com.vayunmathur.library.network.NetworkClient
import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-wide image-loader initialization.
 *
 * TLS CA pinning for `api.maproj.org` is enforced at the Android OS level by `:shop`'s generated
 * `network_security_config.xml`. Both the launcher entry point
 * ([com.vayunmathur.shop.MainActivity]) and intent entry points call [start], which is idempotent.
 */
object AppInit {
    private val started = AtomicBoolean(false)
    private val ready = CompletableDeferred<Unit>()

    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        // Product photos load over HTTP(S) through the first-party proxy and shared image
        // pipeline.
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
