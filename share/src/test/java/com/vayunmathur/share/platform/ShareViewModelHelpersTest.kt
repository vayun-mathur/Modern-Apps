package com.vayunmathur.share.platform

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.testsupport.awaitWithMainIdle
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShareViewModelHelpersTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `resolveDisplayName returns file name for file uri`() {
        val uri = Uri.fromFile(File("/tmp/photos/cat.jpg"))
        assertEquals("cat.jpg", resolveDisplayName(app, uri))
    }

    @Test
    fun `uriToTempFile copies file uri content`() {
        val src = File(app.cacheDir, "src-${System.nanoTime()}.txt").apply { writeText("payload-data") }
        val out = uriToTempFile(app, Uri.fromFile(src))
        assertNotNull(out)
        assertEquals("payload-data", out!!.readText())
    }

    @Test
    fun `uriToTempFile returns null for missing content uri`() {
        val out = uriToTempFile(app, Uri.parse("content://com.example.missing/123"))
        assertNull(out)
    }

    @Test
    fun `viewmodel outgoing uris and clear`() {
        val vm = ShareViewModel(app)
        val f = File(app.cacheDir, "vm-${System.nanoTime()}.txt").apply { writeText("hi") }
        vm.setOutgoingUris(listOf(Uri.fromFile(f)))
        assertEquals(1, vm.outgoingUris.value.size)
        vm.clearOutgoing()
        assertTrue(vm.outgoingUris.value.isEmpty())
        assertTrue(vm.sendUiState.value.outgoingUris.isEmpty())
    }

    @Test
    fun `viewmodel handleShareIntent with text stages a file`() {
        val vm = ShareViewModel(app)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "shared hello text")
        }
        vm.handleShareIntent(intent)
        // Staging is async on IO; wait on the terminal flow value.
        awaitWithMainIdle("outgoing URIs staged from share intent") { vm.outgoingUris.value.isNotEmpty() }
        assertEquals(1, vm.outgoingUris.value.size)
    }

    @Test
    fun `viewmodel handleShareIntent ignores empty intent`() {
        val vm = ShareViewModel(app)
        vm.handleShareIntent(Intent(Intent.ACTION_VIEW))
        assertTrue(vm.outgoingUris.value.isEmpty())
    }

    @Test
    fun `factory creates viewmodel and rejects unknown class`() {
        val factory = ShareViewModelFactory(app)
        val vm = factory.create(ShareViewModel::class.java)
        assertNotNull(vm)
        class OtherVm : androidx.lifecycle.ViewModel()
        try {
            factory.create(OtherVm::class.java)
            throw AssertionError("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Unknown ViewModel"))
        }
    }

    @Test
    fun `connect to ble-only device without host is a no-op`() {
        val vm = ShareViewModel(app)
        // No host/port: must return without crashing or connecting.
        vm.connectToDevice(com.vayunmathur.share.platform.discovery.NearbyDevice(endpointId = "BLE1", endpointName = "Ble", source = com.vayunmathur.share.platform.discovery.DiscoverySource.Ble))
        vm.stopScan()
    }

    @Test
    fun `hasLoaded flips true immediately when startScan begins while keeping scanning state`() {
        val vm = ShareViewModel(app)
        assertEquals(false, vm.hasLoaded.value)
        vm.startScan()
        assertTrue(vm.hasLoaded.value)
        assertTrue(vm.isScanning.value)
        assertTrue(vm.sendUiState.value.isScanning)
        vm.stopScan()
        assertEquals(false, vm.isScanning.value)
        assertEquals(false, vm.sendUiState.value.isScanning)
    }

    @Test
    fun `hasLoaded hydrates restored outgoing uri names before resolving`() {
        val file = File(app.cacheDir, "restored-startup.txt").apply { writeText("hello") }
        try {
            val handle = androidx.lifecycle.SavedStateHandle(
                mapOf("outgoing_uris" to arrayListOf(Uri.fromFile(file).toString())),
            )
            val vm = ShareViewModel(app, handle)
            vm.startScan()
            awaitWithMainIdle("share viewmodel hydrated restored outgoing uris") { vm.hasLoaded.value }
            assertTrue(vm.hasLoaded.value)
            assertTrue(vm.sendUiState.value.isScanning)
            assertEquals(listOf("restored-startup.txt"), vm.sendUiState.value.outgoingDisplayNames)
            vm.stopScan()
        } finally {
            file.delete()
        }
    }

    @Test
    fun `outgoing uris survive process death via SavedStateHandle`() {
        val handle = androidx.lifecycle.SavedStateHandle()
        val firstVm = ShareViewModel(app, handle)
        val uri = Uri.parse("content://com.example.docs/item/42")
        firstVm.setOutgoingUris(listOf(uri))

        val restoredVm = ShareViewModel(app, handle)
        assertEquals(listOf(uri), restoredVm.outgoingUris.value)

        restoredVm.clearOutgoing()
        val clearedVm = ShareViewModel(app, handle)
        assertTrue(clearedVm.outgoingUris.value.isEmpty())
    }

    @Test
    fun `uriToTempFile rejects missing file uris and private storage dirs`() {
        val missing = File(app.cacheDir, "does-not-exist-audit.txt")
        assertNull(uriToTempFile(app, Uri.fromFile(missing)))

        val privateDir =
            File(app.noBackupFilesDir, "secret-audit.txt").apply {
                parentFile?.mkdirs()
                writeText("private")
            }
        try {
            assertNull(uriToTempFile(app, Uri.fromFile(privateDir)))
        } finally {
            privateDir.delete()
        }
    }
}
