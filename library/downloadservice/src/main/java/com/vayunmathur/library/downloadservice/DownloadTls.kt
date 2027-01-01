package com.vayunmathur.library.downloadservice

import java.net.HttpURLConnection
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocketFactory

/**
 * Process-wide TLS socket-factory hook for `:library:downloadservice` connections.
 *
 * `:library:downloadservice` has no `:library:network` dependency by design; host apps wire
 * `DownloadTls.sslSocketFactoryProvider = { NetworkClient.defaultSslSocketFactory }` so every
 * `HttpsURLConnection` in [InitialDownloader] and [ParallelRangeDownloader] pins to the app's
 * reduced CA trust bundle instead of falling back to system CAs.
 */
object DownloadTls {
    @Volatile
    var sslSocketFactoryProvider: (() -> SSLSocketFactory?)? = null

    internal fun applyTo(connection: HttpURLConnection) {
        if (connection is HttpsURLConnection) {
            sslSocketFactoryProvider?.invoke()?.let { connection.sslSocketFactory = it }
        }
    }
}
