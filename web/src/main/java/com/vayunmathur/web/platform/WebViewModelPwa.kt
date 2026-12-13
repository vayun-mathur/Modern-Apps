package com.vayunmathur.web.platform

import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.web.R
import com.vayunmathur.web.data.InstalledSite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "WebViewModel"

// ---- PWA / Installed sites ----

fun WebViewModel.onPwaInfoDetected(tabId: String, info: PwaInfo) {
    pwaInfos[tabId] = info
}

fun WebViewModel.getPwaInfo(tabId: String) = pwaInfos[tabId]

fun WebViewModel.installAsPwa(
    tabId: String,
    url: String,
    pwaInfo: PwaInfo?,
    onResult: (Boolean) -> Unit = {},
) {
    val tabTitle = tabs.find { it.id == tabId }?.title ?: ""
    scope.launch {
        runCatching {
            val origin = BrowserUtils.originFromUrl(url)
            val id = PwaHelper.shortcutId(url)
            val title = PwaHelper.displayTitle(pwaInfo, tabTitle, url)
            val entry = InstalledSite(
                id = id,
                url = url,
                title = title,
                shortName = pwaInfo?.shortName ?: "",
                iconUrl = pwaInfo?.iconUrl,
                faviconUrl = pwaInfo?.faviconUrl,
                themeColor = pwaInfo?.themeColor,
                backgroundColor = pwaInfo?.backgroundColor,
                displayMode = pwaInfo?.displayMode ?: "standalone",
                startUrl = pwaInfo?.startUrl ?: url,
                origin = origin,
            )
            withContext(Dispatchers.IO) {
                repository.installed.upsert(entry)
            }
            val accepted = PwaHelper.requestPinShortcut(
                context = context,
                url = url,
                title = title,
                iconUrl = entry.iconUrl,
                faviconUrl = entry.faviconUrl,
            )
            onResult(accepted)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "installAsPwa failed", e)
            AppMessages.show(context.getString(R.string.pwa_install_failed))
            onResult(false)
        }
    }
}

fun WebViewModel.removeInstalledSite(id: String) {
    scope.launch(Dispatchers.IO) {
        runCatching {
            repository.installed.deleteById(id)
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "removeInstalledSite failed", e)
            AppMessages.show(context.getString(R.string.pwa_remove_failed))
        }
    }
}
