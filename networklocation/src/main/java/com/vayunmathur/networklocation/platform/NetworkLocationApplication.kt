package com.vayunmathur.networklocation.platform

import android.app.Application
import com.vayunmathur.library.downloadservice.DownloadTls
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle

/**
 * Pins offline database downloads (`data.maproj.org`) to [TrustBundle.FIRST_PARTY] at process
 * startup so both interactive UI downloads and headless WorkManager retries use the reduced CA
 * bundle instead of system CAs.
 */
class NetworkLocationApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        DownloadTls.sslSocketFactoryProvider = { NetworkClient.defaultSslSocketFactory }
    }
}
