package com.vayunmathur.office.platform

import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.e2ee.E2eeKeyStore
import com.vayunmathur.e2ee.PqcIdentity
import com.vayunmathur.library.network.SimpleResponse
import com.vayunmathur.library.ui.odf.OdfCell
import com.vayunmathur.library.ui.odf.OdfContentBlock
import com.vayunmathur.library.ui.odf.OdfDocument
import com.vayunmathur.library.ui.odf.OdfParagraph
import com.vayunmathur.library.ui.odf.OdfRow
import com.vayunmathur.library.ui.odf.OdfSheet
import com.vayunmathur.library.ui.odf.OdfSlide
import com.vayunmathur.library.ui.odf.OdfSpan
import com.vayunmathur.library.util.DataStoreUtils
import com.vayunmathur.office.domain.DocumentTreeCrdt
import com.vayunmathur.office.sync.OfficeSync
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Regression tests for ViewModel/sync races, stale-index crashes, key-rotation failure handling,
 * tombstone cleanup, and CRDT double-close safety.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class OfficeViewModelAuditRegressionTest {

    private class MemStore : E2eeKeyStore {
        private val m = HashMap<String, ByteArray>()
        override suspend fun getBytes(name: String): ByteArray? = m[name]
        override suspend fun setBytes(name: String, value: ByteArray, onlyIfAbsent: Boolean) {
            if (onlyIfAbsent && m.containsKey(name)) return
            m[name] = value
        }
    }

    private val app: android.app.Application
        get() = ApplicationProvider.getApplicationContext()

    private var previousTransport: OfficeSync.HttpTransport? = null
    private val appended = mutableListOf<String>()

    private fun channelOf(body: String): String =
        Regex(""""channel":"([^"]+)"""").find(body)?.groupValues?.get(1) ?: ""

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        previousTransport = OfficeSync.httpTransport
        appended.clear()
        OfficeSync.httpTransport = OfficeSync.HttpTransport { url, body ->
            val ch = channelOf(body)
            when {
                url.endsWith("/register") -> SimpleResponse(200, "", "{}", emptyMap(), url)
                url.endsWith("/getkey") ->
                    SimpleResponse(200, "", Base64.encode(OfficeSync.publicBundle), emptyMap(), url)
                url.endsWith("/append") -> {
                    appended.add(ch)
                    SimpleResponse(200, "", """{"seq":1}""", emptyMap(), url)
                }
                url.endsWith("/pull") -> SimpleResponse(200, "", """{"actions":[],"seq":1}""", emptyMap(), url)
                else -> SimpleResponse(404, "", "", emptyMap(), url)
            }
        }
        runBlocking {
            if (runCatching { OfficeSync.identity }.isFailure) {
                OfficeSync.identity = PqcIdentity.loadOrCreate(MemStore(), "audit-sync")
            }
            OfficeSync.init(app)
        }
    }

    @AfterTest
    fun tearDown() {
        OfficeSync.httpTransport = previousTransport
        OfficeSync.stopLive()
        Dispatchers.resetMain()
    }

    @Test
    fun `syncDoc and applyLiveActions ignore mismatched docId to prevent cross-doc leak`() = runTest {
        val vm = OfficeViewModel(app)
        vm.stateMutable.value = OfficeViewModel.ViewState.Loaded(
            OdfDocument.TextDocument(
                title = "Private Doc B",
                content = listOf(OdfContentBlock.Paragraph(OdfParagraph(listOf(OdfSpan("secret B"))))),
            ),
        )
        val keyA = ByteArray(32) { 3 }
        val keyB = ByteArray(32) { 4 }
        val treeB = DocumentTreeCrdt(OfficeSync.deviceId)
        vm.currentDocId = "doc-B"
        vm.currentDocKey = keyB
        vm.currentRole = OfficeRoles.OWNER
        vm.currentTree = treeB
        try {
            vm.syncDoc("doc-A", keyA)
            vm.applyLiveActions(OfficeSync.LiveMsg(t = "actions", seq = 2), "doc-A", keyA)
            assertTrue(appended.isEmpty(), "must not push doc-B content to doc-A: $appended")
        } finally {
            treeB.close()
        }
    }

    @Test
    fun `rotateKey restarts live session so callbacks bind to new key`() = runTest {
        val vm = OfficeViewModel(app)
        val origKey = ByteArray(32) { 11 }
        vm.currentDocId = "doc-rot"
        vm.currentDocKey = origKey
        vm.currentRole = OfficeRoles.OWNER
        vm.currentEpoch = 0
        vm.startLive("doc-rot", origKey)
        val oldPollJob = vm.livePollJob
        try {
            vm.rotateKey("doc-rot")
            assertEquals(1, vm.currentEpoch)
            assertFalse(vm.currentDocKey!!.contentEquals(origKey))
            assertTrue(oldPollJob?.isCancelled == true, "rotateKey must cancel previous live poll bound to old key")
            assertTrue(vm.livePollJob !== oldPollJob, "rotateKey must launch a new live session")
        } finally {
            vm.stopLiveSession()
        }
    }

    @Test
    fun `applyDocTombstone clears online state and presence for active document`() = runTest {
        val vm = OfficeViewModel(app)
        val ds = DataStoreUtils.getInstance(app)
        vm.currentDocId = "doc-tomb"
        vm.currentDocKey = ByteArray(32) { 5 }
        vm.isOnlineMutable.value = true
        vm.remotePresenceMutable.value = listOf(OfficePresence("peer", "Peer", true, 1000L))

        vm.applyDocTombstone(ds, OfficeDocTombstone("doc-tomb", 2000L, "owner"))
        assertFalse(vm.isOnline.value)
        assertTrue(vm.remotePresence.value.isEmpty())
    }

    @Test
    fun `viewmodel sheet slide and text mutations tolerate stale out-of-bounds indices`() {
        val vm = OfficeViewModel(app)

        // Spreadsheet stale indices.
        vm.stateMutable.value = OfficeViewModel.ViewState.Loaded(
            OdfDocument.Spreadsheet(
                title = "S",
                sheets = listOf(OdfSheet("S1", listOf(OdfRow(listOf(OdfCell("a"), OdfCell("b")))))),
            ),
        )
        vm.addRow(0, 99)
        vm.addRow(0, -5)
        vm.deleteColumn(0, -1)
        vm.mergeCells(0, 1, 1, 0, 0)
        vm.unmergeCells(99, 0, 0)
        vm.setColumnWidth(0, -1, 50f)
        vm.setRowHeight(0, -1, 30f)
        val sheet = (vm.state.value as OfficeViewModel.ViewState.Loaded).document as OdfDocument.Spreadsheet
        assertEquals(3, sheet.sheets[0].rows.size)

        // Presentation stale indices.
        vm.stateMutable.value = OfficeViewModel.ViewState.Loaded(
            OdfDocument.Presentation(title = "P", slides = listOf(OdfSlide("S1"), OdfSlide("S2"))),
        )
        vm.addSlide(99)
        vm.deleteSlide(99)
        vm.deleteSlide(-1)
        vm.duplicateSlide(-1)
        vm.duplicateSlide(99)
        vm.moveSlideUp(99)
        vm.moveSlideDown(-1)
        val pres = (vm.state.value as OfficeViewModel.ViewState.Loaded).document as OdfDocument.Presentation
        assertEquals(3, pres.slides.size)

        // Text document stale indices.
        vm.stateMutable.value = OfficeViewModel.ViewState.Loaded(
            OdfDocument.TextDocument(
                title = "T",
                content = listOf(OdfContentBlock.Paragraph(OdfParagraph(listOf(OdfSpan("hi"))))),
            ),
        )
        vm.insertTable(99, 2, 2)
        vm.insertPageBreak(-5)
        vm.insertHyperlink(99, "Example", "https://example.com")
        val textDoc = (vm.state.value as OfficeViewModel.ViewState.Loaded).document as OdfDocument.TextDocument
        assertEquals(4, textDoc.content.size)
    }

    @Test
    fun `crdt close is idempotent`() {
        val tree = DocumentTreeCrdt("dev-test")
        tree.close()
        tree.close()
        assertEquals("", tree.render())
        assertEquals("[]", tree.updateJson("<p>x</p>"))
    }
}
