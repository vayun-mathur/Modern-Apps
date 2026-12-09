package com.vayunmathur.library.wearlink.appstore

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WearSyncProtocolTest {

    @Test
    fun `reconcile with null entry resets on-watch, install-requested, and installed to not-downloaded`() {
        assertEquals(
            PhoneWearState.NOT_DOWNLOADED,
            PhoneWearMachine.reduce(
                PhoneWearState.ON_WATCH,
                PhoneWearEvent.Reconciled(entry = null, catalogVersionCode = 5L),
            ),
        )
        assertEquals(
            PhoneWearState.NOT_DOWNLOADED,
            PhoneWearMachine.reduce(
                PhoneWearState.INSTALL_REQUESTED,
                PhoneWearEvent.Reconciled(entry = null, catalogVersionCode = 5L),
            ),
        )
        assertEquals(
            PhoneWearState.NOT_DOWNLOADED,
            PhoneWearMachine.reduce(
                PhoneWearState.INSTALLED,
                PhoneWearEvent.Reconciled(entry = null, catalogVersionCode = 5L),
            ),
        )
        // FAILED and SENDING are preserved when watch omits the entry.
        assertEquals(
            PhoneWearState.FAILED,
            PhoneWearMachine.reduce(
                PhoneWearState.FAILED,
                PhoneWearEvent.Reconciled(entry = null, catalogVersionCode = 5L),
            ),
        )
        assertEquals(
            PhoneWearState.SENDING,
            PhoneWearMachine.reduce(
                PhoneWearState.SENDING,
                PhoneWearEvent.Reconciled(entry = null, catalogVersionCode = 5L),
            ),
        )
    }

    @Test
    fun `reconcile requires downloadedVersionCode at least catalogVersionCode for on-watch`() {
        val staleDownload = WatchAppEntry(
            packageName = "com.example.a",
            downloadedVersionCode = 4L,
            installedVersionCode = 4L,
            installPending = false,
        )
        assertEquals(
            PhoneWearState.NOT_DOWNLOADED,
            PhoneWearMachine.reduce(
                PhoneWearState.ON_WATCH,
                PhoneWearEvent.Reconciled(staleDownload, catalogVersionCode = 5L),
            ),
        )
        assertEquals(
            PhoneWearState.NOT_DOWNLOADED,
            PhoneWearMachine.reduce(
                PhoneWearState.INSTALLED,
                PhoneWearEvent.Reconciled(staleDownload, catalogVersionCode = 5L),
            ),
        )
        val freshDownload = WatchAppEntry(
            packageName = "com.example.a",
            downloadedVersionCode = 5L,
            installedVersionCode = 4L,
            installPending = false,
        )
        assertEquals(
            PhoneWearState.ON_WATCH,
            PhoneWearMachine.reduce(
                PhoneWearState.NOT_DOWNLOADED,
                PhoneWearEvent.Reconciled(freshDownload, catalogVersionCode = 5L),
            ),
        )
    }

    @Test
    fun `reconcile keeps non-home installed apps installed when catalogVersionCode is zero`() {
        val installedWithLeftover = WatchAppEntry(
            packageName = "com.example.nonhome",
            downloadedVersionCode = 7L,
            installedVersionCode = 7L,
            installPending = false,
        )
        assertEquals(
            PhoneWearState.INSTALLED,
            PhoneWearMachine.reduce(
                PhoneWearState.INSTALLED,
                PhoneWearEvent.Reconciled(installedWithLeftover, catalogVersionCode = 0L),
            ),
        )
        val installedCleaned = WatchAppEntry(
            packageName = "com.example.nonhome",
            downloadedVersionCode = 0L,
            installedVersionCode = 7L,
            installPending = false,
        )
        assertEquals(
            PhoneWearState.INSTALLED,
            PhoneWearMachine.reduce(
                PhoneWearState.ON_WATCH,
                PhoneWearEvent.Reconciled(installedCleaned, catalogVersionCode = 0L),
            ),
        )
        val newerDownloadOnWatch = WatchAppEntry(
            packageName = "com.example.nonhome",
            downloadedVersionCode = 8L,
            installedVersionCode = 7L,
            installPending = false,
        )
        assertEquals(
            PhoneWearState.ON_WATCH,
            PhoneWearMachine.reduce(
                PhoneWearState.INSTALLED,
                PhoneWearEvent.Reconciled(newerDownloadOnWatch, catalogVersionCode = 0L),
            ),
        )
    }

    @Test
    fun `install can be requested from failed state and send-finished only moves from sending`() {
        assertEquals(
            PhoneWearState.INSTALL_REQUESTED,
            PhoneWearMachine.reduce(PhoneWearState.FAILED, PhoneWearEvent.InstallRequested),
        )
        assertEquals(
            PhoneWearState.FAILED,
            PhoneWearMachine.reduce(PhoneWearState.FAILED, PhoneWearEvent.SendFinished(success = true)),
        )
        assertEquals(
            PhoneWearState.INSTALLED,
            PhoneWearMachine.reduce(PhoneWearState.INSTALLED, PhoneWearEvent.SendFinished(success = true)),
        )
        assertEquals(
            PhoneWearState.ON_WATCH,
            PhoneWearMachine.reduce(PhoneWearState.SENDING, PhoneWearEvent.SendFinished(success = true)),
        )
    }

    @Test
    fun `apk hash verify rejects missing files, directories, and non-positive offer sizes`() {
        val dir = Files.createTempDirectory("wear-protocol-hash").toFile()
        try {
            val emptySha = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
            val missing = File(dir, "missing.apk")
            assertFalse(ApkHash.verify(missing, ApkOffer("com.example.a", "A", 1L, 0L, emptySha)))
            assertFalse(ApkHash.verify(dir, ApkOffer("com.example.a", "A", 1L, dir.length(), emptySha)))

            val emptyFile = File(dir, "empty.apk").apply { writeBytes(ByteArray(0)) }
            assertFalse(ApkHash.verify(emptyFile, ApkOffer("com.example.a", "A", 1L, 0L, emptySha)))

            val goodFile = File(dir, "good.apk").apply { writeBytes("valid-apk-bytes".toByteArray()) }
            val goodOffer = ApkOffer(
                "com.example.a",
                "A",
                2L,
                goodFile.length(),
                ApkHash.sha256Hex(goodFile),
            )
            assertTrue(ApkHash.verify(goodFile, goodOffer))
        } finally {
            dir.deleteRecursively()
        }
    }
}
