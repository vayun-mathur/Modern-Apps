package com.vayunmathur.web.ui

import android.webkit.WebView
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.web.R
import com.vayunmathur.web.domain.ShieldsSettings
import com.vayunmathur.web.platform.BrowserTab
import com.vayunmathur.web.platform.FilePickerRequest
import com.vayunmathur.web.platform.WebPlatformLaunchers
import com.vayunmathur.web.platform.WebViewModel
import com.vayunmathur.web.platform.blockedCount
import com.vayunmathur.web.platform.clearLocalNetworkPrompt
import com.vayunmathur.web.platform.clearPermissionPrompt
import com.vayunmathur.web.platform.clearAllTabs
import com.vayunmathur.web.platform.closeTab
import com.vayunmathur.web.platform.denyGeolocation
import com.vayunmathur.web.platform.disposeWebViewApis
import com.vayunmathur.web.platform.farblingConfig
import com.vayunmathur.web.platform.grantGeolocation
import com.vayunmathur.web.platform.BrowserUtils
import com.vayunmathur.web.platform.isNativeSearchUrl
import com.vayunmathur.web.platform.isNewTab
import com.vayunmathur.web.platform.markFreshNavigation
import com.vayunmathur.web.platform.moveTab
import com.vayunmathur.web.platform.nativeSearchQuery
import com.vayunmathur.web.platform.newTab
import com.vayunmathur.web.platform.switchToTab
import com.vayunmathur.web.platform.shields.FarblingConfig
import com.vayunmathur.web.platform.shields.ShieldsWebViewClient

/**
 * Overlays drawn above the browser content: tab switcher, shields panel,
 * permission/geolocation/LAN prompts, link menu, install dialog.
 * Extracted so [BrowserPage] stays a state binder plus content switch.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrowserOverlays(
    viewModel: WebViewModel,
    activeTab: BrowserTab?,
    shieldHost: String?,
    webViewPool: MutableMap<String, WebView>,
    linkContextMenuUrl: String?,
    onLinkMenuDismiss: () -> Unit,
    showInstallDialog: Boolean,
    onInstallDialogDismiss: () -> Unit,
    localNetworkRequest: (() -> Unit)?,
) {
    val context = LocalContext.current
    val linkCopiedText = stringResource(R.string.link_copied)
    val shareLinkTitle = stringResource(R.string.share_link)

    if (viewModel.showTabSwitcher) {
        TabSwitcher(
            tabs = viewModel.tabs,
            activeTabId = viewModel.activeTabId,
            onSwitch = { viewModel.switchToTab(it) },
            onClose = { tabId ->
                webViewPool.remove(tabId)?.let(::destroyPooledWebView)
                viewModel.closeTab(tabId)
            },
            onClearAll = {
                webViewPool.values.toList().forEach(::destroyPooledWebView)
                webViewPool.clear()
                viewModel.clearAllTabs()
            },
            onReorder = { from, to -> viewModel.moveTab(from, to) },
            onNewTab = { viewModel.newTab(isPrivate = viewModel.incognito || viewModel.activeTab?.isPrivate == true) },
            onNewIncognitoTab = { viewModel.newTab(isPrivate = true) },
            onNewWindow = {
                viewModel.showTabSwitcher = false
                com.vayunmathur.web.platform.launchNewWebWindow(context, incognito = false)
            },
            onNewIncognitoWindow = {
                viewModel.showTabSwitcher = false
                com.vayunmathur.web.platform.launchNewWebWindow(context, incognito = true)
            },
            isIncognitoWindow = viewModel.incognito || viewModel.activeTab?.isPrivate == true,
            onDismiss = { viewModel.showTabSwitcher = false },
            modifier = Modifier.fillMaxSize(),
            thumbnailFor = viewModel::thumbnailFor,
            faviconFor = viewModel::faviconFor,
        )
    }

    if (viewModel.showShieldsPanel && shieldHost != null) {
        ShieldsPanel(
            host = shieldHost,
            blockedCount = activeTab?.let { viewModel.blockedCount(it.id) } ?: 0,
            viewModel = viewModel,
            onReload = {
                activeTab?.let { tab ->
                    webViewPool[tab.id]?.let { webView ->
                        val config = if (viewModel.incognito || tab.isPrivate) {
                            FarblingConfig.of(ShieldsSettings.AGGRESSIVE_DEFAULTS, emptyMap())
                        } else {
                            viewModel.farblingConfig()
                        }
                        // Re-register before reloading, not after: document-start scripts
                        // only apply to documents that start loading after the call.
                        (webView.webViewClient as? ShieldsWebViewClient)
                            ?.installFarbling(webView, config)
                        viewModel.markFreshNavigation(tab.id)
                        webView.reload()
                    }
                }
            },
            onDismiss = { viewModel.showShieldsPanel = false },
        )
    }

    viewModel.pendingPermissionPrompt?.let { prompt ->
        PermissionPromptSheet(
            origin = prompt.origin,
            types = prompt.types,
            onGrant = { granted ->
                prompt.onGrant(granted)
                viewModel.clearPermissionPrompt()
            },
            onDeny = {
                prompt.onDeny()
                viewModel.clearPermissionPrompt()
            }
        )
    }

    viewModel.pendingGeolocationPrompt?.let { (origin, _, _) ->
        GeolocationPromptSheet(
            origin = origin,
            onAllow = { viewModel.grantGeolocation() },
            onDeny = { viewModel.denyGeolocation() }
        )
    }

    viewModel.pendingLocalNetworkHost?.let { host ->
        LocalNetworkPromptSheet(
            host = host,
            // Tap-gated: rememberPermissionRequest opens system settings on a
            // denial-without-rationale, so launching this automatically would eject a
            // permanently-denied user out of the app on every LAN page load.
            onAllow = { localNetworkRequest?.invoke() },
            onDeny = { viewModel.clearLocalNetworkPrompt(denied = true) },
        )
    }

    viewModel.pendingWebUsbPrompt?.let { prompt ->
        WebUsbDevicePickerSheet(
            origin = prompt.origin,
            host = prompt.host,
            devices = prompt.devices,
            onSelect = prompt.onSelect,
            onCancel = prompt.onCancel,
        )
    }

    viewModel.pendingHardwarePickerPrompt?.let { prompt ->
        WebHardwarePickerSheet(
            kind = prompt.kind,
            origin = prompt.origin,
            host = prompt.host,
            items = prompt.items,
            isScanning = prompt.isScanning,
            onSelect = prompt.onSelect,
            onCancel = prompt.onCancel,
        )
    }

    viewModel.pendingApiConsentPrompt?.let { prompt ->
        WebApiConsentSheet(
            kind = prompt.kind,
            origin = prompt.origin,
            host = prompt.host,
            onAllow = prompt.onAllow,
            onDeny = prompt.onDeny,
        )
    }

    linkContextMenuUrl?.let { linkUrl ->
        LinkContextMenu(
            url = linkUrl,
            onDismiss = onLinkMenuDismiss,
            onCopyLink = {
                ExternalIntents.copyToClipboard(
                    context,
                    linkUrl,
                    linkUrl,
                )
                com.vayunmathur.library.util.AppMessages.show(linkCopiedText)
            },
            onShareLink = {
                ExternalIntents.shareText(
                    context,
                    linkUrl,
                    shareLinkTitle,
                )
            },
            onOpenInNewTab = if (BrowserUtils.isWebUrl(linkUrl)) {
                { viewModel.newTab(url = linkUrl, isPrivate = viewModel.activeTab?.isPrivate ?: true) }
            } else {
                null
            },
        )
    }

    if (showInstallDialog) {
        InstallAppDialog(
            viewModel = viewModel,
            onDismiss = onInstallDialogDismiss,
        )
    }
}

/**
 * The browser content under the chrome: quick-access on a new tab, otherwise the
 * pooled WebView for the active tab. Extracted so the page body reads as one switch.
 */
@Composable
internal fun BrowserContent(
    viewModel: WebViewModel,
    activeTab: BrowserTab?,
    isNewTabActive: Boolean,
    webViewPool: MutableMap<String, WebView>,
    fullscreenHost: WebFullscreenHost,
    onOpenUrl: (BrowserTab, String) -> Unit,
    onRequestNewTab: (BrowserTab, String) -> Unit,
    onLinkLongPress: (String) -> Unit,
    modifier: Modifier = Modifier,
    onLaunchFilePicker: (FilePickerRequest) -> Unit = {},
    platformLaunchers: WebPlatformLaunchers = WebPlatformLaunchers(),
) {
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val hasLoadedShields by viewModel.hasLoadedShields.collectAsStateWithLifecycle()
    Column(modifier.fillMaxSize()) {
        if (isNewTabActive) {
            DesktopMaxWidthContainer(maxWidth = if (isExpandedWidth()) 960.dp else 720.dp) {
                QuickAccess(
                    bookmarks = bookmarks.take(12),
                    history = history.take(8),
                    onOpenUrl = { url ->
                        activeTab?.let { onOpenUrl(it, url) }
                    },
                    faviconFor = viewModel::faviconFor,
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else if (activeTab != null && isNativeSearchUrl(activeTab.url)) {
            // Self-hosted engine: native Compose results instead of a WebView.
            // Result taps go through the normal tab navigation so history,
            // shields, and thumbnails behave like any other page load.
            key(activeTab.id, activeTab.url) {
                SearchResultsPage(
                    query = nativeSearchQuery(activeTab.url),
                    initialKind = com.vayunmathur.web.platform.nativeSearchKind(activeTab.url),
                    onOpenResult = { url -> onOpenUrl(activeTab, url) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else if (activeTab != null) {
            // Private tabs and incognito windows always use AGGRESSIVE_DEFAULTS with no per-site
            // exceptions, so only normal web tabs wait for persisted ShieldSetting overrides before
            // creating their first WebView (where installFarbling and shouldInterceptRequest read
            // overrides synchronously).
            val canLoadWebView = viewModel.incognito || activeTab.isPrivate || hasLoadedShields
            Box(Modifier.fillMaxSize()) {
                if (canLoadWebView) {
                    // Force a new WebViewBrowser composition per tabId so the AndroidView
                    // factory runs and loads the new URL immediately. Without this, the
                    // same AndroidView instance is reused across tab switches and the old
                    // page remains visible until an update triggers, causing topbar/content
                    // mismatch when an external intent opens a new tab.
                    key(activeTab.id) {
                        WebViewBrowser(
                            tabId = activeTab.id,
                            initialUrl = activeTab.url,
                            viewModel = viewModel,
                            webViewPool = webViewPool,
                            fullscreenHost = fullscreenHost,
                            onRequestNewTab = { url -> onRequestNewTab(activeTab, url) },
                            onLinkLongPress = onLinkLongPress,
                            onLaunchFilePicker = onLaunchFilePicker,
                            platformLaunchers = platformLaunchers,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

private fun destroyPooledWebView(webView: WebView) {
    disposeWebViewApis(webView)
    (webView.parent as? android.view.ViewGroup)?.removeView(webView)
    webView.stopLoading()
    webView.onPause()
    webView.destroy()
}
