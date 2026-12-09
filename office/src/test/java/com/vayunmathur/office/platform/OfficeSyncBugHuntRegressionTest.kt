package com.vayunmathur.office.platform

import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.e2ee.E2ee
import com.vayunmathur.e2ee.E2eeKeyStore
import com.vayunmathur.e2ee.PqcIdentity
import com.vayunmathur.library.network.SimpleResponse
import com.vayunmathur.library.ui.odf.OdfContentBlock
import com.vayunmathur.library.ui.odf.OdfDocument
import com.vayunmathur.library.ui.odf.OdfParagraph
import com.vayunmathur.library.ui.odf.OdfSpan
import com.vayunmathur.office.domain.DocumentTreeCrdt
import com.vayunmathur.office.sync.OfficeSync
import com.vayunmathur.office.sync.sign
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
 * Regression tests for verified CRDT/sync bugs:
 * 1. `syncDoc` / `applyLiveActions` while `state` is `Loading` must never diff `""` and wipe the CRDT.
 * 2. Remote merges via `syncDoc` must set `applyingRemote = true` (no echo `editVersion` bump).
 * 3. `undo()` / `redo()` must bump `editVersion` so in-flight syncs cannot clobber them.
 * 4. Malformed Base64 signatures on `members:`/`keys:`/`owner:`/`title:` channels must be skipped, not abort.
 */
@RunWith(RobolectricTestRunner::class)
@OptIn(ExperimentalCoroutinesApi::class)
class OfficeSyncBugHuntRegressionTest {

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
    private val channels = mutableMapOf<String, List<String>>()
    private val appended = mutableListOf<String>()

    private fun channelOf(body: String): String =
        Regex(""""channel":"([^"]+)"""").find(body)?.groupValues?.get(1) ?: ""

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        previousTransport = OfficeSync.httpTransport
        channels.clear()
        appended.clear()
        OfficeSync.httpTransport = OfficeSync.HttpTransport { url, body ->
            when {
                url.endsWith("/register") -> SimpleResponse(200, "", "{}", emptyMap(), url)
                url.endsWith("/getkey") ->
                    SimpleResponse(200, "", Base64.encode(OfficeSync.publicBundle), emptyMap(), url)
                url.endsWith("/append") -> {
                    appended.add(channelOf(body))
                    SimpleResponse(200, "", """{"seq":1}""", emptyMap(), url)
                }
                url.endsWith("/pull") -> {
                    val items = channels[channelOf(body)] ?: emptyList()
                    val jsonItems = items.joinToString(",") { "\"$it\"" }
                    SimpleResponse(200, "", """{"actions":[$jsonItems],"seq":5}""", emptyMap(), url)
                }
                else -> SimpleResponse(404, "", "", emptyMap(), url)
            }
        }
        runBlocking {
            if (runCatching { OfficeSync.identity }.isFailure) {
                OfficeSync.identity = PqcIdentity.loadOrCreate(MemStore(), "bughunt-sync")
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

    private fun loadedVm(text: String): OfficeViewModel {
        val v = OfficeViewModel(app)
        v.stateMutable.value = OfficeViewModel.ViewState.Loaded(
            OdfDocument.TextDocument(
                title = "Doc",
                content = listOf(OdfContentBlock.Paragraph(OdfParagraph(listOf(OdfSpan(text))))),
            ),
        )
        return v
    }

    @Test
    fun `syncDoc and applyLiveActions while loading do not wipe crdt`() = runTest {
        val seed = loadedVm("precious document content")
        val tree = DocumentTreeCrdt(OfficeSync.deviceId)
        tree.updateJson(seed.exportFlat())

        val vm = OfficeViewModel(app)
        val key = ByteArray(32) { 7 }
        vm.currentDocId = "doc-loading-race"
        vm.currentDocKey = key
        vm.currentRole = OfficeRoles.OWNER
        vm.currentTree = tree
        vm.stateMutable.value = OfficeViewModel.ViewState.Loading
        try {
            vm.syncDoc("doc-loading-race", key)
            vm.applyLiveActions(OfficeSync.LiveMsg(t = "actions", seq = 2), "doc-loading-race", key)
            assertTrue(tree.render().contains("precious document content"), tree.render())
            assertTrue(appended.isEmpty(), "must not push wipe ops while loading: $appended")
        } finally {
            tree.close()
        }
    }

    @Test
    fun `syncDoc remote merge does not bump editVersion and undo redo bump editVersion`() = runTest {
        val vm = loadedVm("initial text")
        val key = ByteArray(32) { 9 }
        vm.currentRole = OfficeRoles.EDITOR
        // Build a signed remote op changing "initial text" -> "remote edit".
        val authorTree = DocumentTreeCrdt(OfficeSync.deviceId)
        try {
            authorTree.updateJson(vm.exportFlat())
            val opsJson = authorTree.updateJson(loadedVm("remote edit").exportFlat())
            val sig = Base64.encode(OfficeSync.sign(opsJson.encodeToByteArray()))
            val signed = vm.syncJson.encodeToString(SignedOp(OfficeSync.deviceId, sig, opsJson))
            channels["doc-no-echo"] = listOf(Base64.encode(E2ee.aesEncrypt(key, signed.encodeToByteArray())))

            val versionBefore = vm.editVersion
            vm.syncDoc("doc-no-echo", key)
            assertEquals(versionBefore, vm.editVersion, "remote merge must not bump local editVersion")

            vm.undo()
            val afterUndo = vm.editVersion
            assertTrue(afterUndo > versionBefore, "undo must bump editVersion")
            vm.redo()
            assertTrue(vm.editVersion > afterUndo, "redo must bump editVersion")
        } finally {
            authorTree.close()
            vm.currentTree?.close()
        }
    }

    @Test
    fun `malformed base64 signature on relay channel does not abort valid records`() = runTest {
        val vm = loadedVm("doc")
        val key = ByteArray(32) { 13 }
        val ownerKey = OfficeSync.publicBundle
        val docId = "doc-bad-b64"

        // One malformed signature record followed by one validly signed record on each channel.
        val goodMember = OfficeMember("peer-1", "Peer", OfficeRoles.EDITOR)
        val goodMemberSig = Base64.encode(OfficeSync.sign(vm.memberSigningBytes(docId, goodMember)))
        val badMemberJson = vm.syncJson.encodeToString(SignedMember(OfficeMember("bad", "", OfficeRoles.OWNER), "!!!not-base64!!!"))
        val goodMemberJson = vm.syncJson.encodeToString(SignedMember(goodMember, goodMemberSig))
        channels["members:$docId"] = listOf(
            Base64.encode(E2ee.aesEncrypt(key, badMemberJson.encodeToByteArray())),
            Base64.encode(E2ee.aesEncrypt(key, goodMemberJson.encodeToByteArray())),
        )

        val goodTitleSig = Base64.encode(OfficeSync.sign(vm.titleSigningBytes(docId, "Clean Title")))
        val badTitleJson = vm.syncJson.encodeToString(SignedTitle("Bad", "%%%invalid%%%"))
        val goodTitleJson = vm.syncJson.encodeToString(SignedTitle("Clean Title", goodTitleSig))
        channels["title:$docId"] = listOf(
            Base64.encode(E2ee.aesEncrypt(key, badTitleJson.encodeToByteArray())),
            Base64.encode(E2ee.aesEncrypt(key, goodTitleJson.encodeToByteArray())),
        )

        val badEpochBlob = Base64.encode(
            vm.syncJson.encodeToString(KeyEpoch(99, emptyMap(), "!!!bad!!!")).encodeToByteArray(),
        )
        channels["keys:$docId"] = listOf(badEpochBlob)

        val badTransferBlob = Base64.encode(
            vm.syncJson.encodeToString(OwnerTransfer("x", "eA==", "!!!bad!!!")).encodeToByteArray(),
        )
        channels["owner:$docId"] = listOf(badTransferBlob)

        val members = vm.fetchMembers(docId, key, ownerKey)
        assertEquals(1, members.size)
        assertEquals("peer-1", members[0].id)
        assertEquals("Clean Title", vm.fetchTitle(docId, key, ownerKey))
        val (epoch, resolvedKey) = vm.fetchCurrentKey(docId, key, ownerKey)
        assertEquals(0, epoch)
        assertTrue(resolvedKey.contentEquals(key))
        val resolvedOwner = vm.fetchOwnerKey(docId, Base64.encode(ownerKey))
        assertTrue(resolvedOwner != null && resolvedOwner.contentEquals(ownerKey))
    }
}
