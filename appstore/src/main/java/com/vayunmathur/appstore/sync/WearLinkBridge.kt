package com.vayunmathur.appstore.sync

import android.content.Context
import android.content.Intent
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.WearStore
import com.vayunmathur.appstore.platform.WearInstallPrompt
import com.vayunmathur.appstore.ui.WearMainActivity
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.wearlink.StreamHeader
import com.vayunmathur.library.wearlink.StreamSink
import com.vayunmathur.library.wearlink.WearLinkListener
import com.vayunmathur.library.wearlink.WearLinkState
import com.vayunmathur.library.wearlink.appstore.ApkHash
import com.vayunmathur.library.wearlink.appstore.ApkOffer
import com.vayunmathur.library.wearlink.appstore.InstallResult
import com.vayunmathur.library.wearlink.appstore.WatchAppEvent
import com.vayunmathur.library.wearlink.appstore.WearCatalog
import com.vayunmathur.library.wearlink.appstore.WearSyncProtocol
import com.vayunmathur.library.wearlink.conduit.ConduitProtocol
import com.vayunmathur.library.wearlink.conduit.WearLinkClientNode
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString

/**
 * Watch side of the Watch conduit client for the App Store: catalog data
 * items, APK offers, APK streams and install requests from the phone.
 * Transport is `WearLinkClientNode` (Messenger to the Watch app's conduit
 * service); this app owns no RFCOMM link. Delivery is bound to this process
 * being alive (the activity starts the node; there is no system wakeup for
 * a dead process), and watch state republishes on conduit Connected.
 *
 * APK bytes only land in app-private storage after the stream verifies
 * against its [ApkOffer] on disk via [ApkHash.verify] (size, then SHA-256)
 * before PackageInstaller ever sees them.
 */
object WearLinkBridge {
    private const val TAG = "WearLinkBridge"
    internal const val REQUEST_NOTIFICATION_TAG = "wear-request"
    private val UNSAFE_PACKAGE_CHARS = charArrayOf('/', '\\', '\u0000')

    private fun isSafePackageName(packageName: String): Boolean =
        packageName.isNotBlank() &&
            !packageName.contains("..") &&
            packageName.indexOfAny(UNSAFE_PACKAGE_CHARS) < 0

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var node: WearLinkClientNode? = null

    /** The live node, created (and started) on first use. */
    fun get(context: Context): WearLinkClientNode {
        val appContext = context.applicationContext
        return node ?: synchronized(this) {
            node ?: create(appContext).also { node = it }
        }
    }

    private fun create(context: Context): WearLinkClientNode {
        val listener = object : WearLinkListener {
            override fun onData(path: String, body: ByteArray) {
                if (path != WearSyncProtocol.CATALOG_PATH) return
                runCatching {
                    WearSyncProtocol.json.decodeFromString<WearCatalog>(body.decodeToString())
                }.onSuccess { WearStore.get(context).setCatalog(it) }
                    .onFailure { Log.status(TAG, "bad catalog push: ${it.message}") }
            }

            override fun onMessage(path: String, body: ByteArray) {
                val store = WearStore.get(context)
                when (path) {
                    WearSyncProtocol.OFFER_PATH -> runCatching {
                        WearSyncProtocol.json.decodeFromString<ApkOffer>(body.decodeToString())
                    }.onSuccess { store.noteOffer(it) }
                        .onFailure { Log.status(TAG, "bad apk offer: ${it.message}") }

                    WearSyncProtocol.REQUEST_STATE_PATH -> publishWatchState(context)

                    WearSyncProtocol.REQUEST_INSTALL_PATH -> {
                        handleInstallRequest(context, store, body.decodeToString())
                    }
                }
            }

            override fun onStreamOpen(path: String, header: StreamHeader): StreamSink? {
                val packageName = WearSyncProtocol.packageFromChannelPath(path) ?: return null
                if (!isSafePackageName(packageName)) {
                    return null
                }
                val store = WearStore.get(context)
                val offer = store.offerFor(packageName) ?: run {
                    Log.error(TAG, "stream for $packageName without an offer; refusing")
                    reportFailure(context, packageName, 0L, "no download offer from the phone")
                    return null
                }
                if (offer.sizeBytes <= 0L || offer.sizeBytes > WearSyncProtocol.MAX_APK_BYTES) {
                    reportFailure(
                        context, packageName, offer.versionCode,
                        "announced APK size is invalid for the watch",
                    )
                    return null
                }
                if (header.totalSize != offer.sizeBytes || !header.sha256.equals(offer.sha256, ignoreCase = true)) {
                    reportFailure(
                        context, packageName, offer.versionCode,
                        "stream header does not match the phone's offer",
                    )
                    return null
                }
                store.applyEvent(packageName, WatchAppEvent.ReceiveStarted)
                return ApkStreamSink(
                    store = store,
                    packageName = packageName,
                    offer = offer,
                    onFailure = { pkg, vc, msg -> reportFailure(context, pkg, vc, msg) },
                    onPublishState = { publishWatchState(context) },
                )
            }
        }
        // Conduit appId = first path segment of the appstore paths (the
        // ConduitProtocol route key), not the RFCOMM handshake capability.
        val client = WearLinkClientNode(
            context,
            ConduitProtocol.routeKey(WearSyncProtocol.CATALOG_PATH),
            listener,
        )
        scope.launch {
            var wasConnected = false
            client.state.collect { linkState ->
                val connected = linkState is WearLinkState.Connected
                if (connected && !wasConnected) {
                    publishWatchState(context)
                    requestCatalogSync(context)
                }
                wasConnected = connected
            }
        }
        return client.also { it.start() }
    }

    internal fun handleInstallRequest(
        context: Context,
        store: WearStore,
        packageName: String,
        isForeground: () -> Boolean = { WearInstallPrompt.isAppForeground(context) },
        onPublishState: () -> Unit = { publishWatchState(context) },
    ) {
        if (packageName.isBlank()) return
        store.noteInstallRequested(packageName)
        onPublishState()
        val launchIntent = Intent(context, WearMainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val appName = store.catalog.value.apps
            .firstOrNull { it.packageName == packageName }?.name
            ?: packageName.substringAfterLast('.')
        WearInstallPrompt.launchOrNotify(
            context = context,
            intent = launchIntent,
            packageName = packageName,
            title = context.getString(R.string.wear_install_request_title, appName),
            body = context.getString(R.string.wear_install_request_body),
            notificationTag = REQUEST_NOTIFICATION_TAG,
            isForeground = isForeground,
        )
    }

    /** Publish this watch's state data item through the live node, if any. */
    fun publishWatchState(context: Context) {
        val store = WearStore.get(context)
        scope.launch {
            val sent = get(context).putData(
                WearSyncProtocol.WATCH_STATE_PATH,
                WearSyncProtocol.json.encodeToString(store.watchState()).encodeToByteArray(),
            )
            if (!sent) Log.status(TAG, "watch state not delivered (no live session)")
        }
    }

    /** Ask the phone to republish the current watch-only catalog snapshot. */
    fun requestCatalogSync(context: Context) {
        scope.launch {
            get(context).sendMessage(WearSyncProtocol.REQUEST_SYNC_PATH, ByteArray(0))
        }
    }

    /** Send an install result message to the phone, if a session is live. */
    fun reportResult(context: Context, result: InstallResult) {
        scope.launch {
            get(context).sendMessage(
                WearSyncProtocol.INSTALL_RESULT_PATH,
                WearSyncProtocol.json.encodeToString(result).encodeToByteArray(),
            )
        }
    }

    private fun reportFailure(
        context: Context,
        packageName: String,
        versionCode: Long,
        message: String,
    ) {
        reportResult(context, InstallResult(packageName, versionCode, false, message))
    }

    /**
     * Writes an inbound stream into a fresh `<pkg>.partial` (always truncating
     * on open so retries never append to stale bytes), tracks write errors,
     * and unconditionally verifies the on-disk file against [offer] via
     * [ApkHash.verify] before moving it into place. Unverified or failed bytes
     * are deleted and reported cleanly, never handed to PackageInstaller.
     */
    internal class ApkStreamSink(
        private val store: WearStore,
        private val packageName: String,
        private val offer: ApkOffer,
        private val onFailure: (String, Long, String) -> Unit,
        private val onPublishState: () -> Unit,
    ) : StreamSink {
        private val target: File = store.apkFile(packageName)
        internal val partial: File = File(target.parentFile, "$packageName.partial")
        private var output: OutputStream? = null
        private var bytesWritten = 0L
        private var writeFailed = false
        private var writeError: String? = null

        init {
            // Clear any leftover partial from a prior interrupted transfer so an
            // empty or failed stream can never verify stale bytes on disk.
            if (partial.exists()) partial.delete()
        }

        override val resumeOffset: Long = 0L

        override fun prefixStream(): InputStream? = null

        override fun write(bytes: ByteArray, offset: Long) {
            if (writeFailed) return
            val maxBytes = minOf(offer.sizeBytes, WearSyncProtocol.MAX_APK_BYTES)
            if (bytesWritten + bytes.size > maxBytes) {
                writeFailed = true
                writeError = "stream exceeded announced APK size"
                runCatching { output?.close() }
                output = null
                throw IOException(writeError)
            }
            try {
                val out = output ?: run {
                    partial.parentFile?.mkdirs()
                    FileOutputStream(partial, false).also { output = it }
                }
                out.write(bytes)
                bytesWritten += bytes.size
            } catch (expected: IOException) {
                writeFailed = true
                writeError = expected.message ?: "could not write APK bytes"
                Log.error(TAG, "write failed for $packageName", expected)
                runCatching { output?.close() }
                output = null
                throw expected
            }
        }

        override fun close(verified: Boolean) {
            try {
                output?.flush()
                output?.close()
            } catch (expected: IOException) {
                writeFailed = true
                writeError = expected.message ?: "could not close APK stream"
                Log.error(TAG, "close failed for $packageName", expected)
            } finally {
                output = null
            }

            val onDiskValid = verified && !writeFailed && ApkHash.verify(partial, offer)
            if (onDiskValid && movePartialIntoPlace()) {
                store.recordVerifiedDownload(packageName, offer.versionCode)
            } else {
                partial.delete()
                store.applyEvent(packageName, WatchAppEvent.ReceiveFinished(verified = false))
                val reason = when {
                    writeFailed -> writeError ?: "failed to save downloaded APK on watch"
                    !onDiskValid -> "download did not match the size/hash the phone announced"
                    else -> "could not store verified APK on watch"
                }
                onFailure(packageName, offer.versionCode, reason)
            }
            store.clearOffer(packageName)
            onPublishState()
        }

        private fun movePartialIntoPlace(): Boolean {
            if (partial.renameTo(target)) return true
            if (target.exists() && target.delete() && partial.renameTo(target)) return true
            return false
        }
    }
}
