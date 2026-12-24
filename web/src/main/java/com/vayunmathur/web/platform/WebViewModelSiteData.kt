package com.vayunmathur.web.platform

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebStorage
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.web.R
import com.vayunmathur.web.data.DownloadEntry
import com.vayunmathur.web.data.StorageInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "WebViewModelSiteData"

// ---- File chooser ----

fun WebViewModel.requestFileChooser(
    callback: android.webkit.ValueCallback<Array<Uri>>,
) {
    // Settle any previous pending callback first: leaving a WebView filePathCallback
    // uninvoked permanently deadlocks <input type="file"> for that WebView.
    pendingFileChooserCallback?.onReceiveValue(null)
    pendingFileChooserCallback = callback
}

fun WebViewModel.clearFileChooser() {
    pendingFileChooserCallback?.onReceiveValue(null)
    pendingFileChooserCallback = null
}

fun WebViewModel.deliverFileChooserResult(uris: Array<Uri>?) {
    pendingFileChooserCallback?.onReceiveValue(uris)
    pendingFileChooserCallback = null
}

// ---- Site storage footprint ----

fun WebViewModel.updateStorageFootprint(
    origin: String,
    cookieCount: Int,
    hasLocalStorage: Boolean,
    hasIndexedDb: Boolean,
    hasServiceWorker: Boolean,
    estBytes: Long,
    isPrivateTab: Boolean = false
) {
    // Persisted site-data rows are visible outside the private tab (site-data
    // screen, settings count); a private visit must not create or refresh one.
    if (isPrivateTab || incognito) return
    scope.launch(Dispatchers.IO) {
        runCatching {
            val existing = repository.storage.byOrigin(origin)
            val info = if (existing != null) {
                existing.copy(
                    cookieCount = cookieCount,
                    hasLocalStorage = hasLocalStorage || existing.hasLocalStorage,
                    hasIndexedDb = hasIndexedDb || existing.hasIndexedDb,
                    hasServiceWorker = hasServiceWorker || existing.hasServiceWorker,
                    estimatedBytes = if (estBytes > 0) estBytes else existing.estimatedBytes,
                    lastSeen = System.currentTimeMillis()
                )
            } else {
                StorageInfo(
                    origin = origin,
                    host = BrowserUtils.hostFromUrl(origin),
                    cookieCount = cookieCount,
                    hasLocalStorage = hasLocalStorage,
                    hasIndexedDb = hasIndexedDb,
                    hasServiceWorker = hasServiceWorker,
                    estimatedBytes = estBytes,
                    lastSeen = System.currentTimeMillis()
                )
            }
            repository.storage.upsert(info)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "updateStorageFootprint failed", e)
        }
    }
}

fun WebViewModel.clearSiteData(origin: String) {
    scope.launch {
        runCatching {
            withContext(Dispatchers.IO) {
                repository.storage.deleteOrigin(origin)
                repository.permissions.deleteOrigin(origin)
                webUsbPermissionStore.clearOrigin(origin)
                webHardwarePermissionStore.clearOrigin(origin)
            }
            // The rows above are only this app's bookkeeping: the cookies and DOM storage
            // themselves live in the WebView profile and survive a DB-only clear, so the next
            // visit re-reports the same footprint and the row comes back.
            runCatching { originStateClearer.clear(origin) }
                .onFailure { Log.status(TAG, "origin WebView state clear failed", it) }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "clearSiteData failed", e)
            AppMessages.show(context.getString(R.string.site_data_clear_failed))
        }
    }
}

/**
 * Clears one origin's live WebView-profile state (cookies, DOM storage quota).
 * Split out from [WebViewModel.clearSiteData] so tests can substitute a fake:
 * Robolectric's CookieManager shadow silently drops expired-cookie writes, so the
 * real jar is unobservable in unit tests, while on a device the expired write below
 * is exactly what deletes the cookie.
 */
/** Public only because [WebViewModel]'s public constructor takes one; prefer the default. */
fun interface OriginStateClearer {
    fun clear(origin: String)

    /** Clears cookies and DOM storage for every origin in the WebView profile. */
    fun clearAll() {}
}

/** Default [OriginStateClearer]: expires the origin's cookies and drops its DOM storage quota. */
object WebViewCookieClearer : OriginStateClearer {
    override fun clear(origin: String) {
        val cm = CookieManager.getInstance()
        cm.getCookie(origin)?.split(";")?.forEach { pair ->
            val name = pair.substringBefore("=").trim()
            if (name.isNotEmpty()) cm.setCookie(origin, "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT")
        }
        cm.flush()
        WebStorage.getInstance().deleteOrigin(origin)
    }

    override fun clearAll() {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.flush()
        WebStorage.getInstance().deleteAllData()
    }
}

fun WebViewModel.clearAllSiteData() {
    scope.launch {
        runCatching {
            withContext(Dispatchers.IO) {
                repository.storage.clearAll()
                repository.permissions.clearAll()
                webUsbPermissionStore.clearAll()
                webHardwarePermissionStore.clearAll()
            }
            // Same as clearSiteData(origin): wipe the live WebView cookies and DOM storage
            // too, otherwise every site stays logged in and repopulates on the next visit.
            runCatching { originStateClearer.clearAll() }
                .onFailure { Log.status(TAG, "clearAll WebView state failed", it) }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "clearAllSiteData failed", e)
            AppMessages.show(context.getString(R.string.site_data_clear_failed))
        }
    }
}

// ---- Downloads ----

fun WebViewModel.addDownload(
    url: String,
    fileName: String,
    mime: String?,
    length: Long,
    isPrivateTab: Boolean = false
) {
    // The file itself still downloads (the user asked for it); only the
    // persisted record — URL + file name in the shared downloads list — is
    // suppressed for a private tab, mirroring recordHistoryVisit.
    if (isPrivateTab || incognito) return
    scope.launch(Dispatchers.IO) {
        runCatching {
            val entry = DownloadEntry(url = url, fileName = fileName, mimeType = mime, contentLength = length)
            repository.downloads.upsert(entry)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "addDownload failed", e)
        }
    }
}

fun WebViewModel.clearAllDownloads() {
    scope.launch(Dispatchers.IO) {
        runCatching {
            repository.downloads.clearAll()
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "clearAllDownloads failed", e)
            AppMessages.show(context.getString(R.string.downloads_clear_failed))
        }
    }
}
