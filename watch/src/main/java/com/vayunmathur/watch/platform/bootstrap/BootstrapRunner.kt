package com.vayunmathur.watch.platform.bootstrap

import android.content.Context
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.StaticMirror
import com.vayunmathur.watch.data.WatchPrefs
import com.vayunmathur.watch.domain.bootstrap.AdbClient
import com.vayunmathur.watch.domain.bootstrap.AdbTransport
import com.vayunmathur.watch.domain.bootstrap.ApkSigningVerifier
import com.vayunmathur.watch.domain.bootstrap.BootstrapApks
import com.vayunmathur.watch.service.ConduitService
import com.vayunmathur.watch.service.MediaSessionBridge
import com.vayunmathur.watch.service.WatchFacesBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Steps of one bootstrap run, rendered by the Bootstrap screen. */
enum class BootstrapStep {
    PAIRING,
    PAIRED,
    CONNECTING,
    FETCHING_INDEX,
    DOWNLOADING,
    VERIFYING,
    INSTALLING,
    STARTING,
    DONE,
    FAILED,
}

/** One progress update from [BootstrapRunner]. */
data class BootstrapProgress(
    val step: BootstrapStep,
    val detail: String = "",
    val fraction: Float = 0f,
)

/**
 * Bootstraps a bare watch from the phone: downloads the watch + app-store
 * APKs from the signed watch-variant repo, verifies them (entry.json index
 * hash, APK hash, pinned release signer), then installs them over ADB and
 * starts the watch conduit. After this run the conduit/App Store flow owns
 * the watch; this runner is never needed again unless the watch is reset.
 */
object BootstrapRunner {
    private const val TAG = "Bootstrap"

    suspend fun run(
        context: Context,
        transport: AdbTransport,
        onProgress: (BootstrapProgress) -> Unit,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val client = AdbClient(transport, AdbIdentityStore.loadOrCreate(context))
            try {
                val failure =
                    runCatching { runBootstrap(context, client, onProgress) }.exceptionOrNull()
                if (failure != null) {
                    Log.error(TAG, "bootstrap failed", failure)
                    onProgress(
                        BootstrapProgress(
                            BootstrapStep.FAILED,
                            failure.message ?: failure.javaClass.simpleName,
                        ),
                    )
                    false
                } else {
                    true
                }
            } finally {
                runCatching { client.close() }
            }
        }

    private suspend fun runBootstrap(
        context: Context,
        client: AdbClient,
        onProgress: (BootstrapProgress) -> Unit,
    ) {
        onProgress(BootstrapProgress(BootstrapStep.CONNECTING))
        client.connect()
        val repoBase = StaticMirror.BASE + BootstrapApks.REPO_PATH
        onProgress(BootstrapProgress(BootstrapStep.FETCHING_INDEX, client.deviceBanner))
        val indexBytes = NetworkClient.getBytes(BootstrapApks.indexUrl(repoBase))
        val entryJarBytes = NetworkClient.getBytes(BootstrapApks.entryJarUrl(repoBase))
        val pinnedIndexHash = BootstrapApks.entryIndexSha256FromJar(entryJarBytes)
        check(pinnedIndexHash != null) { "watch repo entry.jar is malformed" }
        val indexHash = MessageDigest.getInstance("SHA-256").digest(indexBytes).toHex()
        check(indexHash.equals(pinnedIndexHash, ignoreCase = true)) {
            "watch repo index does not match entry.json"
        }
        val apks = BootstrapApks.resolve(indexBytes.decodeToString())
        val cacheDir = File(context.cacheDir, "bootstrap").apply { mkdirs() }
        apks.forEachIndexed { index, apk ->
            val file = File(cacheDir, apk.fileName.substringAfterLast('/'))
            onProgress(
                BootstrapProgress(
                    BootstrapStep.DOWNLOADING,
                    apk.packageName,
                    index.toFloat() / apks.size,
                ),
            )
            download(repoBase + "/" + apk.fileName, file)
            onProgress(BootstrapProgress(BootstrapStep.VERIFYING, apk.packageName))
            check(ApkSigningVerifier.verify(file, apk.sha256)) {
                "downloaded ${apk.packageName} failed signature verification"
            }
            onProgress(BootstrapProgress(BootstrapStep.INSTALLING, apk.packageName))
            client.install(file, apk.packageName.substringAfterLast('.'))
            file.delete()
        }
        onProgress(BootstrapProgress(BootstrapStep.STARTING))
        client.shell(
            "pm grant ${BootstrapApks.WATCH_PACKAGE} android.permission.BLUETOOTH_CONNECT; " +
                "pm grant ${BootstrapApks.WATCH_PACKAGE} android.permission.POST_NOTIFICATIONS; " +
                "am start -n ${BootstrapApks.WATCH_PACKAGE}/com.vayunmathur.watch.wear.ui.WearMainActivity",
        )
        val installed = client.shell("pm list packages ${BootstrapApks.WATCH_PACKAGE}")
        check(installed.contains(BootstrapApks.WATCH_PACKAGE)) {
            "watch app did not appear after install"
        }
        // Persist completion and wake the conduit under NonCancellable so
        // backgrounding or rotating the screen during blocking ADB install can
        // never drop the setup-complete flag after the watch is provisioned.
        val appContext = context.applicationContext
        withContext(NonCancellable) {
            WatchPrefs.markSetupComplete(appContext)
            ConduitService.reconnect(appContext)
            MediaSessionBridge.start(appContext)
            WatchFacesBridge.start(appContext)
        }
        onProgress(BootstrapProgress(BootstrapStep.DONE, client.deviceBanner, 1f))
    }

    private suspend fun download(
        url: String,
        target: File,
    ) {
        NetworkClient.stream(url) { stream, response ->
            check(response.isSuccess && stream != null) { "HTTP ${response.status} for $url" }
            target.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = stream.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
            }
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
