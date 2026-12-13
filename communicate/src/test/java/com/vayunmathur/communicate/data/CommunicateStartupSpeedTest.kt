package com.vayunmathur.communicate.data

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceClient
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceSession
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceThreadCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Tracking state for startup-speed provider query assertions. */
private object StartupProviderProbe {
    val queriedUris: MutableList<String> = Collections.synchronizedList(mutableListOf())
    var failSimpleConversations: Boolean = false
    var returnNullSimpleConversations: Boolean = false
    var failPhoneBatchQuery: Boolean = false

    fun reset() {
        queriedUris.clear()
        failSimpleConversations = false
        returnNullSimpleConversations = false
        failPhoneBatchQuery = false
    }
}

private open class ProbingTelephonyProvider : FakeTelephonyProvider() {
    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor {
        StartupProviderProbe.queriedUris += uri.toString()
        return super.query(uri, projection, selection, selectionArgs, sortOrder)
    }
}

private class ProbingSmsProvider : ProbingTelephonyProvider()

private class ProbingMmsProvider : ProbingTelephonyProvider()

private class NullableSimpleConversationsProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? {
        val text = uri.toString()
        StartupProviderProbe.queriedUris += text
        if (text.contains("simple=true") && StartupProviderProbe.returnNullSimpleConversations) {
            return null
        }
        if (text.contains("simple=true") && StartupProviderProbe.failSimpleConversations) {
            throw IllegalStateException("OEM does not support simple=true")
        }
        val rows =
            when {
                text.contains("canonical-addresses") -> FakeTelephonyState.canonicalRows
                else -> FakeTelephonyState.threadRows
            }
        return cursorFor(projection, rows)
    }
}

private class ProbingContactsProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = null

    override fun insert(
        uri: Uri,
        values: ContentValues?,
    ): Uri? = null

    override fun delete(
        uri: Uri,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = 0

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? {
        val text = uri.toString()
        StartupProviderProbe.queriedUris += text
        val isLookup = text.contains("phone_lookup")
        if (!isLookup && StartupProviderProbe.failPhoneBatchQuery) {
            return null
        }
        return cursorFor(
            projection,
            if (isLookup) FakeContactsState.lookupRows else FakeContactsState.phoneRows,
        )
    }
}

/**
 * Unit tests for communicate startup and thread-list speedups:
 * - Parallel 5-line merge (`mergeThreadLines`).
 * - SIM `conversations?simple=true` fast path + fallback on null/error.
 * - Batched `ContactNameLookup` (single Phone query, zero N+1 PhoneLookup IPCs, fallback on failure).
 * - Google Voice disk cache round-trip, corruption handling, authUser keying, and sign-out clearing.
 * - `CommunicateViewModel` cached-first `hasLoaded`, non-blocking share targets, and background GV merge.
 */
@RunWith(RobolectricTestRunner::class)
class CommunicateStartupSpeedTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val context: Context get() = app

    @BeforeTest
    fun setUp() {
        FakeTelephonyState.reset()
        FakeContactsState.reset()
        StartupProviderProbe.reset()
        GoogleVoiceThreadCache.clear(context)
        Robolectric.setupContentProvider(ProbingSmsProvider::class.java, "sms")
        Robolectric.setupContentProvider(ProbingMmsProvider::class.java, "mms")
        Robolectric.setupContentProvider(NullableSimpleConversationsProvider::class.java, "mms-sms")
        Robolectric.setupContentProvider(ProbingContactsProvider::class.java, ContactsContract.AUTHORITY)
        shadowOf(app).grantPermissions(
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_SMS,
        )
    }

    @AfterTest
    fun tearDown() {
        GoogleVoiceClient.baseOverrideForTest = null
        GoogleVoiceThreadCache.clear(context)
        runBlocking { GoogleVoiceSession.get(context).signOut() }
    }

    // -- 1. Parallel 5-line merge --

    @Test
    fun `mergeThreadLines runs all five line loaders concurrently and sorts newest first`() =
        runBlocking {
            val barrier = CountDownLatch(5)

            fun barrierLoader(
                line: CommunicateLine,
                ts: Long,
            ): suspend () -> List<SmsThread> =
                {
                    barrier.countDown()
                    assertTrue(
                        barrier.await(5, TimeUnit.SECONDS),
                        "Expected all 5 line loaders to run concurrently",
                    )
                    listOf(sampleThread(id = ts, line = line, ts = ts))
                }

            val merged =
                mergeThreadLines(
                    Dispatchers.IO,
                    barrierLoader(CommunicateLine.Sim, 2_000L),
                    barrierLoader(CommunicateLine.GoogleVoice, 5_000L),
                    barrierLoader(CommunicateLine.WhatsApp, 1_000L),
                    barrierLoader(CommunicateLine.Signal, 4_000L),
                    barrierLoader(CommunicateLine.Rcs, 3_000L),
                )

            assertEquals(
                listOf(5_000L, 4_000L, 3_000L, 2_000L, 1_000L),
                merged.map { it.timestampMillis },
            )
            assertEquals(
                listOf(
                    CommunicateLine.GoogleVoice,
                    CommunicateLine.Signal,
                    CommunicateLine.Rcs,
                    CommunicateLine.Sim,
                    CommunicateLine.WhatsApp,
                ),
                merged.map { it.line },
            )
        }

    // -- 2. SIM conversations?simple=true fast path + fallback --

    @Test
    fun `loadSmsThreads uses simple conversations fast path without scanning sms or mms tables`() {
        FakeTelephonyState.canonicalRows =
            listOf(
                mapOf("_id" to "1", "address" to "+14155550102"),
                mapOf("_id" to "2", "address" to "+14155550103"),
                mapOf("_id" to "3", "address" to "+14155550199"),
            )
        FakeTelephonyState.threadRows =
            listOf(
                mapOf(
                    Telephony.Threads._ID to 10L,
                    Telephony.Threads.DATE to 8_000L,
                    Telephony.Threads.MESSAGE_COUNT to 4,
                    Telephony.Threads.RECIPIENT_IDS to "1 2",
                    Telephony.Threads.SNIPPET to "Group hello",
                    Telephony.Threads.READ to 1,
                ),
                mapOf(
                    Telephony.Threads._ID to 11L,
                    Telephony.Threads.DATE to 9_000L,
                    Telephony.Threads.MESSAGE_COUNT to 2,
                    Telephony.Threads.RECIPIENT_IDS to "1",
                    Telephony.Threads.SNIPPET to "Direct unread",
                    Telephony.Threads.READ to 0,
                ),
                mapOf(
                    Telephony.Threads._ID to 12L,
                    Telephony.Threads.DATE to 9_500L,
                    Telephony.Threads.MESSAGE_COUNT to 0,
                    Telephony.Threads.RECIPIENT_IDS to "3",
                    Telephony.Threads.SNIPPET to "",
                    Telephony.Threads.READ to 1,
                ),
            )
        FakeContactsState.phoneRows =
            listOf(
                contactRow("Alice", "+1 (415) 555-0102"),
                contactRow("Bob", "415-555-0103"),
            )

        val threads = CommunicateRepository.loadSmsThreads(context)
        assertEquals(2, threads.size)

        val direct = threads[0]
        assertEquals(11L, direct.threadId)
        assertEquals("+14155550102", direct.address)
        assertEquals("Alice", direct.displayName)
        assertEquals("Direct unread", direct.snippet)
        assertEquals(9_000L, direct.timestampMillis)
        assertEquals(1, direct.unreadCount)
        assertFalse(direct.isGroup)

        val group = threads[1]
        assertEquals(10L, group.threadId)
        assertTrue(group.isGroup)
        assertEquals("Alice, Bob", group.displayName)
        assertEquals(listOf("+14155550102", "+14155550103"), group.participants)
        assertEquals(0, group.unreadCount)

        // Verify ZERO full SMS/MMS scans and ZERO N+1 PhoneLookup queries.
        assertFalse(StartupProviderProbe.queriedUris.any { it.startsWith("content://sms") })
        assertFalse(StartupProviderProbe.queriedUris.any { it.startsWith("content://mms/") || it == "content://mms" })
        assertFalse(StartupProviderProbe.queriedUris.any { it.contains("phone_lookup") })
        assertEquals(
            1,
            StartupProviderProbe.queriedUris.count {
                it ==
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                        .toString()
            },
        )
    }

    @Test
    fun `loadSmsThreads falls back to sms and mms scan when simple conversations throws or returns null`() {
        FakeTelephonyState.smsRows =
            listOf(
                mapOf(
                    Telephony.Sms._ID to 1L,
                    Telephony.Sms.THREAD_ID to 20L,
                    Telephony.Sms.ADDRESS to "+14155550102",
                    Telephony.Sms.BODY to "fallback msg",
                    Telephony.Sms.DATE to 7_000L,
                    Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
                    Telephony.Sms.READ to 0,
                    Telephony.Sms.STATUS to Telephony.Sms.STATUS_NONE,
                    Telephony.Sms.SUBSCRIPTION_ID to -1,
                ),
            )
        FakeContactsState.phoneRows = listOf(contactRow("Alice", "4155550102"))

        StartupProviderProbe.failSimpleConversations = true
        val afterThrow = CommunicateRepository.loadSmsThreads(context)
        assertEquals(1, afterThrow.size)
        assertEquals("fallback msg", afterThrow.single().snippet)
        assertEquals("Alice", afterThrow.single().displayName)
        assertFalse(StartupProviderProbe.queriedUris.any { it.contains("phone_lookup") })

        StartupProviderProbe.reset()
        StartupProviderProbe.returnNullSimpleConversations = true
        val afterNull = CommunicateRepository.loadSmsThreads(context)
        assertEquals(1, afterNull.size)
        assertEquals("fallback msg", afterNull.single().snippet)
        assertEquals("Alice", afterNull.single().displayName)
    }

    // -- 3. Batched contact lookup --

    @Test
    fun `contact lookup matches normalized and national numbers without false collisions`() {
        val lookup =
            ContactNameLookup.fromEntries(
                listOf(
                    "+1 (415) 555-0102" to "Alice",
                    "+44 20 7946 0958" to "Charlie",
                    "911" to "Emergency",
                ),
            )
        assertEquals("Alice", lookup.resolve("+14155550102"))
        assertEquals("Alice", lookup.resolve("4155550102"))
        assertEquals("Alice", lookup.resolve("(415) 555-0102"))
        assertEquals("Charlie", lookup.resolve("020 7946 0958"))
        assertEquals("Charlie", lookup.resolve("0044 20 7946 0958"))
        assertEquals("Emergency", lookup.resolve("911"))
        // Distinct area code, country code, or short-code suffix must not collide.
        assertNull(lookup.resolve("+16505550102"))
        assertNull(lookup.resolve("+444155550102"))
        assertNull(lookup.resolve("+14155550911"))
        assertNull(lookup.resolve("  "))
    }

    @Test
    fun `contact lookup falls back to PhoneLookup only when batch Phone query fails`() {
        FakeContactsState.phoneRows = listOf(contactRow("Alice", "+14155550102"))
        FakeContactsState.lookupRows =
            listOf(
                mapOf(ContactsContract.PhoneLookup.DISPLAY_NAME_PRIMARY to "Fallback Name"),
            )
        val batched = ContactNameLookup.load(context)
        assertEquals("Alice", batched.resolve("+14155550102"))
        assertNull(batched.resolve("+19995550000"))
        assertFalse(StartupProviderProbe.queriedUris.any { it.contains("phone_lookup") })

        StartupProviderProbe.reset()
        StartupProviderProbe.failPhoneBatchQuery = true
        val fallback = ContactNameLookup.load(context)
        assertEquals("Fallback Name", fallback.resolve("+19995550000"))
        assertTrue(StartupProviderProbe.queriedUris.any { it.contains("phone_lookup") })
    }

    // -- 4. Google Voice local disk cache + sign-out clearing --

    @Test
    fun `google voice thread cache round trips keys by authUser handles corruption and clears on signOut`() =
        runBlocking {
            val session = GoogleVoiceSession.get(context)
            session.save("SAPISID=abc123; other=x", "APIKEY", "0")

            val cachedRow = sampleThread(id = 42L, line = CommunicateLine.GoogleVoice, ts = 12_000L, remoteId = "t.1")
            GoogleVoiceThreadCache.write(context, "0", listOf(cachedRow))

            assertEquals(listOf(cachedRow), CommunicateRepository.loadCachedGoogleVoiceThreads(context))
            assertTrue(GoogleVoiceThreadCache.read(context, expectedAuthUser = "1").isEmpty())

            // Corrupt JSON never throws and degrades cleanly to empty.
            GoogleVoiceThreadCache.cacheFile(context).writeText("{not valid json")
            assertTrue(GoogleVoiceThreadCache.read(context, expectedAuthUser = "0").isEmpty())

            // Write again, then verify signOut deletes the cache file and returns empty.
            GoogleVoiceThreadCache.write(context, "0", listOf(cachedRow))
            assertTrue(GoogleVoiceThreadCache.cacheFile(context).exists())
            session.signOut()
            assertFalse(GoogleVoiceThreadCache.cacheFile(context).exists())
            assertTrue(CommunicateRepository.loadCachedGoogleVoiceThreads(context).isEmpty())
        }

    @Test
    fun `live google voice fetch populates disk cache and falls back to cache on HTTP failure`() =
        runBlocking {
            var failServer = false
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            val threadBody =
                "[[[\"t.+14152124034\",1,[[\"h1\",1786409649630,\"+12133945548\"," +
                    "[\"+14152124034\",\"+14152124034\",null,null,null,null,0],10,1,null,null,null," +
                    "\"Cached hello\",null,null,5,1,null,\"+14152124034\",0]],null,[[\"+14152124034\"]]]]]"
            server.createContext("/") { ex ->
                ex.requestBody.readBytes()
                val (status, resp) = if (failServer) 500 to "error" else 200 to threadBody
                val bytes = resp.encodeToByteArray()
                ex.sendResponseHeaders(status, bytes.size.toLong())
                ex.responseBody.use { it.write(bytes) }
            }
            server.start()
            try {
                GoogleVoiceSession.get(context).save("SAPISID=abc123; other=x", "APIKEY", "0")
                GoogleVoiceClient.baseOverrideForTest = "http://127.0.0.1:${server.address.port}/"

                val live = CommunicateRepository.fetchLiveGoogleVoiceThreads(context)
                assertNotNull(live)
                assertEquals(1, live.size)
                assertEquals("Cached hello", live.single().snippet)

                // Cached read hits disk with no HTTP request needed even while server is down.
                failServer = true
                assertNull(CommunicateRepository.fetchLiveGoogleVoiceThreads(context))
                val fromCache = CommunicateRepository.loadCachedGoogleVoiceThreads(context)
                assertEquals(1, fromCache.size)
                assertEquals("Cached hello", fromCache.single().snippet)
                val fallback = CommunicateRepository.loadGoogleVoiceThreads(context)
                assertEquals(fromCache, fallback)
            } finally {
                server.stop(0)
            }
        }

    // -- 5. CommunicateViewModel non-blocking startup + background GV merge --

    @Test
    fun `viewModel flips hasLoaded on local and cached threads while live GV and share targets are blocked`() {
        val simThread = sampleThread(id = 1L, line = CommunicateLine.Sim, ts = 5_000L, snippet = "sim")
        val cachedGv =
            sampleThread(
                id = 2L,
                line = CommunicateLine.GoogleVoice,
                ts = 4_000L,
                snippet = "gv-cached",
                remoteId = "t.old",
            )
        val freshGv =
            sampleThread(
                id = 3L,
                line = CommunicateLine.GoogleVoice,
                ts = 9_000L,
                snippet = "gv-live",
                remoteId = "t.new",
            )

        val liveGvGate = CompletableDeferred<List<SmsThread>?>()
        val shareStarted = CountDownLatch(1)
        val shareRelease = CountDownLatch(1)
        val publishedSnapshots = Collections.synchronizedList(mutableListOf<List<SmsThread>>())

        val vm =
            CommunicateViewModel(
                application = app,
                canLoad = { true },
                loadLocalAndCached = { listOf(simThread, cachedGv) },
                loadLiveGoogleVoice = { liveGvGate.await() },
                loadMergedLive = { listOf(freshGv, simThread) },
                publishShareTargets = { _, rows ->
                    shareStarted.countDown()
                    shareRelease.await(5, TimeUnit.SECONDS)
                    publishedSnapshots += rows
                },
                ioDispatcher = Dispatchers.IO,
            )

        // Route.Loading resolves immediately before either live GV or share targets finish.
        awaitMainCondition { vm.hasLoaded.value }
        assertEquals(listOf(simThread, cachedGv), vm.threads.value)
        assertTrue(shareStarted.await(5, TimeUnit.SECONDS))

        // Completing background GV refresh merges fresh GV rows in place and re-sorts.
        liveGvGate.complete(listOf(freshGv))
        awaitMainCondition { vm.threads.value?.any { it.snippet == "gv-live" } == true }
        assertEquals(listOf(freshGv, simThread), vm.threads.value)

        shareRelease.countDown()
    }

    @Test
    fun `viewModel keeps cached GV threads when background live GV refresh fails`() {
        val simThread = sampleThread(id = 1L, line = CommunicateLine.Sim, ts = 5_000L, snippet = "sim")
        val cachedGv =
            sampleThread(
                id = 2L,
                line = CommunicateLine.GoogleVoice,
                ts = 4_000L,
                snippet = "gv-cached",
                remoteId = "t.old",
            )
        val liveGvFinished = CountDownLatch(1)

        val vm =
            CommunicateViewModel(
                application = app,
                canLoad = { true },
                loadLocalAndCached = { listOf(simThread, cachedGv) },
                loadLiveGoogleVoice = {
                    liveGvFinished.countDown()
                    null
                },
                loadMergedLive = { listOf(simThread, cachedGv) },
                publishShareTargets = { _, _ -> },
                ioDispatcher = Dispatchers.IO,
            )

        awaitMainCondition { vm.hasLoaded.value }
        assertTrue(liveGvFinished.await(5, TimeUnit.SECONDS))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(simThread, cachedGv), vm.threads.value)
    }

    @Test
    fun `refreshThreads cancels stale startup GV refresh so old responses cannot overwrite newer rows`() {
        val simThread = sampleThread(id = 1L, line = CommunicateLine.Sim, ts = 5_000L, snippet = "sim")
        val staleGv =
            sampleThread(
                id = 2L,
                line = CommunicateLine.GoogleVoice,
                ts = 3_000L,
                snippet = "gv-stale",
                remoteId = "t.stale",
            )
        val newerGv =
            sampleThread(
                id = 3L,
                line = CommunicateLine.GoogleVoice,
                ts = 8_000L,
                snippet = "gv-newer",
                remoteId = "t.newer",
            )
        val startupGvGate = CompletableDeferred<List<SmsThread>?>()

        val vm =
            CommunicateViewModel(
                application = app,
                canLoad = { true },
                loadLocalAndCached = { listOf(simThread) },
                loadLiveGoogleVoice = { startupGvGate.await() },
                loadMergedLive = { listOf(newerGv, simThread) },
                publishShareTargets = { _, _ -> },
                ioDispatcher = Dispatchers.IO,
            )

        awaitMainCondition { vm.hasLoaded.value }
        val refreshed = runBlocking { vm.refreshThreads() }
        assertEquals(listOf(newerGv, simThread), refreshed)
        // Completing the stale startup deferred must not replace the newer refresh result.
        startupGvGate.complete(listOf(staleGv))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(newerGv, simThread), vm.threads.value)
    }

    private fun awaitMainCondition(predicate: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!predicate()) {
            shadowOf(Looper.getMainLooper()).idle()
            if (System.nanoTime() >= deadline) {
                throw AssertionError("Timed out waiting for ViewModel condition")
            }
            Thread.sleep(10)
        }
    }

    private fun contactRow(
        name: String,
        number: String,
    ): Map<String, Any?> =
        mapOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY to name,
            ContactsContract.CommonDataKinds.Phone.NUMBER to number,
        )

    private fun sampleThread(
        id: Long,
        line: CommunicateLine,
        ts: Long,
        snippet: String = "msg-$id",
        remoteId: String? = null,
    ): SmsThread =
        SmsThread(
            threadId = id,
            address = "+14155550102",
            displayName = "Alice",
            snippet = snippet,
            timestampMillis = ts,
            unreadCount = 0,
            line = line,
            remoteId = remoteId,
        )
}
