package com.vayunmathur.library.downloadservice

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.vayunmathur.library.util.DataStoreUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class OfflineModelGateTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun initWorkManager() {
        val config =
            Configuration
                .Builder()
                .setExecutor(SynchronousExecutor())
                .setTaskExecutor(SynchronousExecutor())
                .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    /**
     * Simulates a cold process start where DataStore has persisted values on disk,
     * while [DataStoreUtils]'s synchronous in-memory mirror is still empty.
     */
    private fun resetSyncMirrorToColdStart(ds: DataStoreUtils) {
        val mirrorField =
            DataStoreUtils::class.java.getDeclaredField("mirror").apply {
                isAccessible = true
            }

        @Suppress("UNCHECKED_CAST")
        val mirror = mirrorField.get(ds) as MutableStateFlow<Any>
        val emptyPrefs =
            Class
                .forName("androidx.datastore.preferences.core.PreferencesFactory")
                .getMethod("createEmpty")
                .invoke(null)
        mirror.value = emptyPrefs
    }

    private fun waitForText(text: String) {
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText(text).assertIsDisplayed()
    }

    @Test
    fun coldStartWithEmptyMirrorAndPersistedMarkersPassesGateOffline() {
        initWorkManager()
        val ds = DataStoreUtils.getInstance(context)
        val dir = context.getExternalFilesDir(null)
        assertNotNull(dir)

        val payloadA = "gemma-weights-part-a".toByteArray()
        val payloadB = "gemma-tokenizer-part-b".toByteArray()
        val fileA =
            File(dir, "offline_cold/a.bin").apply {
                parentFile?.mkdirs()
                writeBytes(payloadA)
            }
        val fileB =
            File(dir, "offline_cold/b.bin").apply {
                parentFile?.mkdirs()
                writeBytes(payloadB)
            }
        val models =
            listOf(
                ModelDownloadItem(
                    url = "http://127.0.0.1:1/a.bin",
                    fileName = "offline_cold/a.bin",
                    description = "Cold Model A",
                    sha256 = sha256(payloadA),
                    expectedBytes = payloadA.size.toLong(),
                ),
                ModelDownloadItem(
                    url = "http://127.0.0.1:1/b.bin",
                    fileName = "offline_cold/b.bin",
                    description = "Cold Model B",
                    sha256 = sha256(payloadB),
                    expectedBytes = payloadB.size.toLong(),
                ),
            )
        val specs =
            models.map {
                DownloadSpec(it.fileName, it.description, it.url, it.sha256, it.expectedBytes)
            }
        val workName = ModelDownloadWorker.uniqueName(specs)

        try {
            runBlocking {
                ds.setString("verified_offline_cold/a.bin", sha256(payloadA))
                ds.setString("verified_offline_cold/b.bin", sha256(payloadB))
                ds.setDouble("progress_offline_cold/a.bin", 1.0)
                ds.setDouble("progress_offline_cold/b.bin", 1.0)
            }
            resetSyncMirrorToColdStart(ds)

            // Synchronous mirror is empty, just like frame 1 of a cold launch.
            assertNull(ds.getString("verified_offline_cold/a.bin"))
            assertEquals(GateState.Checking, initialGateState(dir, ds, specs))

            composeRule.setContent {
                MaterialTheme {
                    InitialModelDownloadChecker(ds = ds, models = models) {
                        Text("MAIN PAGE")
                    }
                }
            }

            waitForText("MAIN PAGE")
            val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(workName).get()
            assertTrue(infos.isEmpty(), "WorkManager must never be enqueued when models are already verified")
        } finally {
            fileA.delete()
            fileB.delete()
            fileA.parentFile?.delete()
            runBlocking {
                ds.removeKeys(
                    listOf(
                        "verified_offline_cold/a.bin",
                        "verified_offline_cold/b.bin",
                        "progress_offline_cold/a.bin",
                        "progress_offline_cold/b.bin",
                    ),
                )
            }
        }
    }

    @Test
    fun missingMarkerVerifiesOnDiskSha256OfflineAndPassesGate() {
        initWorkManager()
        val ds = DataStoreUtils.getInstance(context)
        val dir = context.getExternalFilesDir(null)
        assertNotNull(dir)

        val payload = "self-heal-model-payload".toByteArray()
        val expectedSha = sha256(payload)
        val file =
            File(dir, "offline_heal/model.bin").apply {
                parentFile?.mkdirs()
                writeBytes(payload)
            }
        val models =
            listOf(
                ModelDownloadItem(
                    url = "http://127.0.0.1:1/heal.bin",
                    fileName = "offline_heal/model.bin",
                    description = "Self Heal Model",
                    sha256 = expectedSha,
                    expectedBytes = payload.size.toLong(),
                ),
            )
        val specs =
            models.map {
                DownloadSpec(it.fileName, it.description, it.url, it.sha256, it.expectedBytes)
            }
        val workName = ModelDownloadWorker.uniqueName(specs)

        try {
            runBlocking {
                ds.removeKeys(listOf("verified_offline_heal/model.bin", "progress_offline_heal/model.bin"))
            }
            assertEquals(GateState.Checking, initialGateState(dir, ds, specs))

            composeRule.setContent {
                MaterialTheme {
                    InitialModelDownloadChecker(ds = ds, models = models) {
                        Text("MAIN PAGE")
                    }
                }
            }

            waitForText("MAIN PAGE")
            runBlocking {
                assertEquals(expectedSha, ds.getStringAwait("verified_offline_heal/model.bin"))
            }
            val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(workName).get()
            assertTrue(infos.isEmpty(), "WorkManager must not run when offline SHA-256 verification succeeds")
        } finally {
            file.delete()
            file.parentFile?.delete()
            runBlocking {
                ds.removeKeys(
                    listOf(
                        "verified_offline_heal/model.bin",
                        "progress_offline_heal/model.bin",
                        "speed_offline_heal/model.bin",
                    ),
                )
            }
        }
    }

    @Test
    fun wrongSha256WithMatchingSizeStaysOnDownloadScreen() {
        initWorkManager()
        val ds = DataStoreUtils.getInstance(context)
        val dir = context.getExternalFilesDir(null)
        assertNotNull(dir)

        val expectedPayload = "expected-model-bytes".toByteArray()
        val corruptPayload = "corrupted-file-bytes".toByteArray()
        assertEquals(expectedPayload.size, corruptPayload.size)

        val file =
            File(dir, "offline_bad_sha/model.bin").apply {
                parentFile?.mkdirs()
                writeBytes(corruptPayload)
            }
        val models =
            listOf(
                ModelDownloadItem(
                    url = "http://127.0.0.1:1/bad.bin",
                    fileName = "offline_bad_sha/model.bin",
                    description = "Corrupt Model",
                    sha256 = sha256(expectedPayload),
                    expectedBytes = expectedPayload.size.toLong(),
                ),
            )
        val specs =
            models.map {
                DownloadSpec(it.fileName, it.description, it.url, it.sha256, it.expectedBytes)
            }
        val workName = ModelDownloadWorker.uniqueName(specs)

        try {
            runBlocking {
                ds.removeKeys(listOf("verified_offline_bad_sha/model.bin"))
            }

            composeRule.setContent {
                MaterialTheme {
                    InitialModelDownloadChecker(ds = ds, models = models) {
                        Text("MAIN PAGE")
                    }
                }
            }

            waitForText("Corrupt Model")
            assertTrue(composeRule.onAllNodesWithText("MAIN PAGE").fetchSemanticsNodes().isEmpty())
            runBlocking {
                assertNull(ds.getStringAwait("verified_offline_bad_sha/model.bin"))
            }
        } finally {
            WorkManager.getInstance(context).cancelUniqueWork(workName)
            file.delete()
            file.parentFile?.delete()
        }
    }

    @Test
    fun missingOrWrongSizeFileFailsOfflineVerificationAndShowsDownloadScreen() {
        initWorkManager()
        val ds = DataStoreUtils.getInstance(context)
        val dir = context.getExternalFilesDir(null)
        assertNotNull(dir)

        val expectedPayload = "full-size-payload".toByteArray()
        val truncatedFile =
            File(dir, "offline_trunc/model.bin").apply {
                parentFile?.mkdirs()
                writeBytes("short".toByteArray())
            }
        val models =
            listOf(
                ModelDownloadItem(
                    url = "http://127.0.0.1:1/trunc.bin",
                    fileName = "offline_trunc/model.bin",
                    description = "Truncated Model",
                    sha256 = sha256(expectedPayload),
                    expectedBytes = expectedPayload.size.toLong(),
                ),
            )
        val specs =
            models.map {
                DownloadSpec(it.fileName, it.description, it.url, it.sha256, it.expectedBytes)
            }
        val workName = ModelDownloadWorker.uniqueName(specs)

        try {
            runBlocking {
                ds.setString("verified_offline_trunc/model.bin", sha256(expectedPayload))
                assertEquals(GateState.NeedsDownload, initialGateState(dir, ds, specs))
                assertFalse(verifyFilesOffline(dir, ds, specs))
            }

            composeRule.setContent {
                MaterialTheme {
                    InitialModelDownloadChecker(ds = ds, models = models) {
                        Text("MAIN PAGE")
                    }
                }
            }

            waitForText("Truncated Model")
            assertTrue(composeRule.onAllNodesWithText("MAIN PAGE").fetchSemanticsNodes().isEmpty())

            // Deleting the file entirely still fails offline verification.
            assertTrue(truncatedFile.delete())
            runBlocking {
                assertFalse(verifyFilesOffline(dir, ds, specs))
            }
        } finally {
            WorkManager.getInstance(context).cancelUniqueWork(workName)
            truncatedFile.delete()
            truncatedFile.parentFile?.delete()
            runBlocking {
                ds.removeKeys(listOf("verified_offline_trunc/model.bin"))
            }
        }
    }

    @Test
    fun downloadScreenCancelsPendingWorkAndExitsWhenVerifiedMarkersAppearOffline() {
        initWorkManager()
        val ds = DataStoreUtils.getInstance(context)
        val dir = context.getExternalFilesDir(null)
        assertNotNull(dir)

        val payload = "belt-and-suspenders-payload".toByteArray()
        val expectedSha = sha256(payload)
        val file =
            File(dir, "offline_belt/model.bin").apply {
                parentFile?.mkdirs()
                writeBytes(payload)
            }
        val spec =
            DownloadSpec(
                fileName = "offline_belt/model.bin",
                description = "Belt Model",
                url = "http://127.0.0.1:1/belt.bin",
                sha256 = expectedSha,
                expectedBytes = payload.size.toLong(),
            )
        val specs = listOf(spec)
        val workName = ModelDownloadWorker.uniqueName(specs)
        val exited = AtomicBoolean(false)

        try {
            runBlocking {
                ds.removeKeys(listOf("verified_offline_belt/model.bin"))
            }

            composeRule.setContent {
                MaterialTheme {
                    InitialDownloadScreen(
                        ds = ds,
                        specs = specs,
                        onAllDownloaded = { exited.set(true) },
                    )
                }
            }

            val wm = WorkManager.getInstance(context)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                wm.getWorkInfosForUniqueWork(workName).get().any { it.state == WorkInfo.State.ENQUEUED }
            }
            assertFalse(exited.get())

            // Simulate markers becoming available while WorkManager stays ENQUEUED offline.
            runBlocking {
                markVerified(ds, spec)
            }

            composeRule.waitUntil(timeoutMillis = 5_000L) { exited.get() }
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                wm.getWorkInfosForUniqueWork(workName).get().all { it.state == WorkInfo.State.CANCELLED }
            }
        } finally {
            WorkManager.getInstance(context).cancelUniqueWork(workName)
            file.delete()
            file.parentFile?.delete()
            runBlocking {
                ds.removeKeys(listOf("verified_offline_belt/model.bin"))
            }
        }
    }
}
