package com.vayunmathur.backup.data.backend

import android.content.Context
import androidx.core.net.toUri
import com.vayunmathur.backup.data.BackendType
import com.vayunmathur.backup.data.BackupSettings
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle

/** Builds the active [BackupBackend] from persisted [BackupSettings]. */
object BackendFactory {
    fun create(context: Context, settings: BackupSettings): BackupBackend? =
        when (settings.backendType) {
            BackendType.NONE -> null
            BackendType.SAF -> settings.safTreeUri
                ?.takeIf { it.isNotBlank() }
                ?.let { SafBackend(context.applicationContext, it.toUri()) }
            BackendType.WEBDAV -> settings.webdavUrl
                .takeIf { it.isNotBlank() }
                ?.let {
                    // User-supplied WebDAV/Nextcloud servers span arbitrary CAs, so SYSTEM
                    // is the narrowest valid trust bundle; initialize here too for headless
                    // worker/transport processes that never opened MainActivity.
                    NetworkClient.init(context.applicationContext, TrustBundle.SYSTEM)
                    WebDavBackend(it, settings.webdavUser, settings.webdavPassword)
                }
        }
}
