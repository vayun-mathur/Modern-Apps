package com.vayunmathur.madeveloper.platform

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.madeveloper.data.DevSocketTransport
import com.vayunmathur.madeveloper.data.GitHostRepository
import com.vayunmathur.madeveloper.domain.DevMessage
import com.vayunmathur.madeveloper.domain.DevProtocol
import com.vayunmathur.madeveloper.domain.InstallPhase
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Canned git-host replies keyed by URL fragment; records every requested URL. */
class FakeGitHost {
    val requested = mutableListOf<String>()
    var failWith: IOException? = null

    private fun commitsJson(start: Int, count: Int): String =
        (start until start + count).joinToString(",", "[", "]") { i ->
            """{"sha":"${"sha%04d".format(i)}${"x".repeat(30)}","author":"vayun","time":"2026-11-16T0${i % 10}:00:00Z","subject":"commit $i","body":"body $i"}"""
        }

    val fetcher: suspend (String) -> String = { url ->
        synchronized(requested) { requested += url }
        failWith?.let { throw it }
        when {
            url.endsWith("/api/repos") ->
                """[{"name":"Modern-Apps","defaultBranch":"main","headSha":"aabbccdd11223344","headSubject":"top subject","headTime":"2026-11-16T10:00:00Z"},{"name":"MAOS","defaultBranch":"main","headSha":"1111222233334444","headSubject":"maos subject","headTime":"2026-11-15T10:00:00Z"}]"""
            url.contains("/api/repos/Modern-Apps/commits") ->
                if (url.contains("after=")) commitsJson(30, 2) else commitsJson(0, 30)
            url.contains("/api/repos/MAOS/commits") -> commitsJson(100, 3)
            url.contains("/api/repos/Modern-Apps/tree") || url.contains("/api/repos/MAOS/tree") ->
                if (url.contains("path=src")) {
                    """[{"name":"Main.kt","type":"blob","size":120},{"name":"logo.png","type":"blob","size":99}]"""
                } else {
                    """[{"name":"README.md","type":"blob","size":42},{"name":"src","type":"tree"}]"""
                }
            url.contains("/file") && url.contains("logo.png") ->
                """{"path":"src/logo.png","size":99,"isBinary":true,"truncated":false,"sha":"def4567890abcdef"}"""
            url.contains("/file") ->
                """{"path":"src/Main.kt","size":20,"isBinary":false,"truncated":false,"sha":"abc1234567","content":"fun main() {\n    println(1)\n}\n"}"""
            url.endsWith("/api/repos/Modern-Apps") || url.endsWith("/api/repos/MAOS") -> {
                val name = url.substringAfterLast("/")
                """{"name":"$name","defaultBranch":"main","branches":[{"name":"main","sha":"11111111aaaa","time":"2026-11-15T00:00:00Z"},{"name":"dev","sha":"22222222bbbb","time":"2026-11-14T00:00:00Z"}],"recentCommits":[{"sha":"recent0001aaaa","author":"vayun","time":"2026-11-15T01:00:00Z","subject":"recent work","body":"notes"}]}"""
            }
            url.contains("/tests.json") ->
                """{"latest":{"id":"a","sha":"abc123","subject":"fix thing","status":"passed","failed":2,"tests":10,"coverage":{"covered":50,"total":100}},"running":{"id":"r","sha":"fff000","subject":"running now","status":"running","failed":0,"tests":0},"history":[{"id":"b","sha":"def456","subject":"old run","status":"failed","failed":1,"tests":5}]}"""
            url.contains("/issues.json") ->
                """{"repos":[{"github":"vayun-mathur/Modern-Apps","issues":[{"number":7,"title":"Bug one","author":"vayun","comments":3,"labels":[{"name":"bug"}],"updated_at":"2026-01-01"}]}]}"""
            url.contains("/prs.json") ->
                """{"repos":[{"repo":"Modern-Apps","prs":[{"number":12,"title":"Add thing","author":"vayun"}]}]}"""
            url.contains("index-v2.json") ->
                """{"packages":{"com.example.app":{"metadata":{"name":{"en-US":"Example"},"summary":{"en-US":"Demo app"}},"versions":{"h1":{"file":{"name":"/a_1.apk","size":100},"manifest":{"versionCode":1,"versionName":"1.0"}}}}}}"""
            else -> throw IOException("unexpected url: $url")
        }
    }
}

/**
 * Git-host fake whose commits pages are labelled by the `branch=` query value,
 * and whose page for one chosen request shape is held back until [gate] opens.
 * This makes an in-flight page arrive strictly after a later request settled:
 * the ordering a slow network gives branch switching in production.
 */
class BranchGatedGitHost(
    private val gatedBranch: String,
    private val gateLoadMore: Boolean,
) {
    val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
    val requested = mutableListOf<String>()

    private fun commitsJson(branch: String, start: Int, count: Int): String =
        (start until start + count).joinToString(",", "[", "]") { i ->
            """{"sha":"$branch-sha-$i-${"x".repeat(24)}","author":"vayun","time":"2026-11-16T00:00:00Z","subject":"on $branch $i","body":""}"""
        }

    val fetcher: suspend (String) -> String = { url ->
        synchronized(requested) { requested += url }
        when {
            url.contains("/commits") -> {
                val branch = url.substringAfter("branch=").substringBefore("&")
                val loadMore = url.contains("after=")
                if (branch == gatedBranch && loadMore == gateLoadMore) gate.await()
                if (loadMore) commitsJson(branch, 30, 2) else commitsJson(branch, 0, 30)
            }
            url.endsWith("/api/repos/Modern-Apps") ->
                """{"name":"Modern-Apps","defaultBranch":"main","branches":[{"name":"main","sha":"11111111aaaa"},{"name":"dev","sha":"22222222bbbb"}],"recentCommits":[{"sha":"recent0001aaaa","author":"vayun","time":"2026-11-15T01:00:00Z","subject":"recent work","body":""}]}"""
            else -> throw IOException("unexpected url: $url")
        }
    }
}

/** In-memory push socket: the test emits server messages and reads replies. */
class FakeTransport : DevSocketTransport {
    val incoming = MutableSharedFlow<DevMessage>(extraBufferCapacity = 16)
    override val messages: Flow<DevMessage> = incoming
    val sent = mutableListOf<String>()
    var closed = false
    override suspend fun send(text: String) {
        synchronized(sent) { sent += text }
    }
    override suspend fun close() {
        closed = true
    }
}

@RunWith(RobolectricTestRunner::class)
class MaDevViewModelTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val host = FakeGitHost()

    @BeforeTest fun setUp() {
        PairingStore(app).clear()
    }

    private fun vm(): MaDevViewModel {
        val viewModel = MaDevViewModel(app)
        viewModel.repo = GitHostRepository(host.fetcher)
        return viewModel
    }

    private fun await(desc: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (cond()) return
            Thread.sleep(25)
        }
        assertTrue(cond(), "timed out: $desc")
    }

    @Test fun refreshLoadsHomeStateAndSkipsWhenLoaded() {
        val viewModel = vm()
        assertFalse(viewModel.hasLoaded.value)
        viewModel.refresh()
        await("home loaded") { viewModel.state.repos.size == 2 && viewModel.state.tests != null }
        assertTrue(viewModel.hasLoaded.value)
        assertEquals(false, viewModel.state.loading)
        assertNull(viewModel.state.error)
        assertEquals("Modern-Apps", viewModel.state.repos[0].name)
        assertEquals("passed", viewModel.state.tests?.latest?.status)
        assertEquals(50.0, viewModel.state.tests?.coveragePct ?: 0.0, 0.01)
        assertEquals("Bug one", viewModel.state.issues.single().title)
        assertEquals("Add thing", viewModel.state.prs.single().title)
        val requestCount = synchronized(host.requested) { host.requested.size }
        viewModel.loadHome()
        // loadHome is a no-op once repos are present (and starts no reload).
        assertEquals(requestCount, synchronized(host.requested) { host.requested.size })
        assertEquals("Modern-Apps", viewModel.repoByName("Modern-Apps")?.name)
        assertNull(viewModel.repoByName("nope"))
    }

    @Test fun refreshSurfacesHostFailureAsError() {
        host.failWith = IOException("HTTP 404 for https://git.maproj.org/api/repos")
        val viewModel = vm()
        viewModel.refresh()
        await("error shown") { viewModel.state.error != null }
        assertTrue(viewModel.hasLoaded.value)
        assertEquals("Content not found.", viewModel.state.error)
        assertFalse(viewModel.state.loading)
    }

    @Test fun loadHomeFlipsHasLoadedEvenWhenReposEmpty() {
        val viewModel = MaDevViewModel(app)
        viewModel.repo = GitHostRepository(
            fetcher = { url ->
                when {
                    url.endsWith("/api/repos") -> "[]"
                    url.contains("/tests.json") -> """{"history":[]}"""
                    url.contains("/issues.json") -> """{"repos":[]}"""
                    url.contains("/prs.json") -> """{"repos":[]}"""
                    else -> throw IOException("unexpected url: $url")
                }
            },
        )
        viewModel.deviceRegistrar = { com.vayunmathur.madeveloper.domain.DevRegistration("d", "t", "111111") }
        viewModel.transportFactory = { _, _ -> FakeTransport() }
        viewModel.loadHome()
        await("empty home settled") { viewModel.hasLoaded.value && !viewModel.state.loading }
        assertTrue(viewModel.state.repos.isEmpty())
        assertNull(viewModel.state.error)
    }

    @Test fun loadHomeHydratesCachedReposBeforeSlowNetworkSettles() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val store = object : com.vayunmathur.madeveloper.data.LastGoodStore {
            override fun read(key: String): com.vayunmathur.madeveloper.data.LastGoodEntry? =
                if (key == "repos") {
                    com.vayunmathur.madeveloper.data.LastGoodEntry(
                        """[{"name":"Cached-Repo","defaultBranch":"main","headSha":"12345678","headSubject":"cached","headTime":"2026-11-16T10:00:00Z"}]""",
                        1_700_000_000_000L,
                    )
                } else {
                    null
                }
            override fun write(
                key: String,
                text: String,
                fetchedAtMillis: Long,
                etag: String?,
                lastModified: String?,
            ) = Unit
        }
        val viewModel = MaDevViewModel(app)
        viewModel.repo = GitHostRepository(
            fetcher = { url ->
                gate.await()
                host.fetcher(url)
            },
            lastGood = store,
        )
        viewModel.deviceRegistrar = { com.vayunmathur.madeveloper.domain.DevRegistration("d", "t", "111111") }
        viewModel.transportFactory = { _, _ -> FakeTransport() }
        viewModel.loadHome()
        await("cached home hydrated") { viewModel.hasLoaded.value }
        assertEquals(listOf("Cached-Repo"), viewModel.state.repos.map { it.name })
        gate.complete(Unit)
        await("live home replaced cache") { viewModel.state.repos.size == 2 }
    }

    @Test fun loadHomeHydratesPartialCacheWithoutCachedReposImmediately() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val store =
            object : com.vayunmathur.madeveloper.data.LastGoodStore {
                override fun read(key: String): com.vayunmathur.madeveloper.data.LastGoodEntry? =
                    if (key == "tests") {
                        com.vayunmathur.madeveloper.data.LastGoodEntry(
                            """{"latest":{"id":"c","sha":"abc123","subject":"cached ci","status":"passed","failed":0,"tests":5},"history":[]}""",
                            1_700_000_000_000L,
                        )
                    } else {
                        null
                    }

                override fun write(
                    key: String,
                    text: String,
                    fetchedAtMillis: Long,
                    etag: String?,
                    lastModified: String?,
                ) = Unit
            }
        val viewModel = MaDevViewModel(app)
        viewModel.repo =
            GitHostRepository(
                fetcher = { url ->
                    gate.await()
                    host.fetcher(url)
                },
                lastGood = store,
            )
        viewModel.deviceRegistrar = { com.vayunmathur.madeveloper.domain.DevRegistration("d", "t", "111111") }
        viewModel.transportFactory = { _, _ -> FakeTransport() }
        viewModel.loadHome()
        await("partial cache hydrated") { viewModel.hasLoaded.value }
        assertEquals("cached ci", viewModel.state.tests?.latest?.subject)
        assertTrue(viewModel.state.repos.isEmpty())
        assertTrue(viewModel.state.loading)
        gate.complete(Unit)
        await("live home completed") { !viewModel.state.loading }
        assertEquals(2, viewModel.state.repos.size)
        assertEquals("fix thing", viewModel.state.tests?.latest?.subject)
        assertFalse(viewModel.state.stale)
    }

    @Test fun loadHomeOnEmptyCacheFlipsHasLoadedOnFirstSuccessAndAppliesProgressively() {
        val reposGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val testsGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val issuesGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val prsGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val viewModel = MaDevViewModel(app)
        viewModel.repo =
            GitHostRepository(
                fetcher = { url ->
                    when {
                        url.endsWith("/api/repos") -> reposGate.await()
                        url.contains("/tests.json") -> testsGate.await()
                        url.contains("/issues.json") -> issuesGate.await()
                        url.contains("/prs.json") -> prsGate.await()
                    }
                    host.fetcher(url)
                },
            )
        viewModel.deviceRegistrar = { com.vayunmathur.madeveloper.domain.DevRegistration("d", "t", "111111") }
        viewModel.transportFactory = { _, _ -> FakeTransport() }
        viewModel.loadHome()

        // Release only tests first: hasLoaded flips true while loading stays true.
        testsGate.complete(Unit)
        await("first endpoint unblocked home") { viewModel.hasLoaded.value && viewModel.state.tests != null }
        assertTrue(viewModel.state.loading)
        assertTrue(viewModel.state.repos.isEmpty())
        assertTrue(viewModel.state.issues.isEmpty())
        assertTrue(viewModel.state.prs.isEmpty())
        assertNull(viewModel.state.error)

        // Release repos next: repos appear progressively while issues/prs are still in flight.
        reposGate.complete(Unit)
        await("repos arrived progressively") { viewModel.state.repos.size == 2 }
        assertTrue(viewModel.state.loading)
        assertTrue(viewModel.state.issues.isEmpty())

        // Release remaining endpoints: loading clears once all 4 complete.
        issuesGate.complete(Unit)
        prsGate.complete(Unit)
        await("all home endpoints settled") { !viewModel.state.loading }
        assertEquals("Bug one", viewModel.state.issues.single().title)
        assertEquals("Add thing", viewModel.state.prs.single().title)
        assertFalse(viewModel.state.stale)
        assertNull(viewModel.state.error)
    }

    @Test fun loadHomeOnEmptyCacheWaitsForSuccessOrAllFailuresBeforeFlippingHasLoaded() {
        val reposGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val testsGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val issuesGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val prsGate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val viewModel = MaDevViewModel(app)
        viewModel.repo =
            GitHostRepository(
                fetcher = { url ->
                    val (gate, status) =
                        when {
                            url.endsWith("/api/repos") -> reposGate to 404
                            url.contains("/tests.json") -> testsGate to 503
                            url.contains("/issues.json") -> issuesGate to 503
                            url.contains("/prs.json") -> prsGate to 503
                            else -> null to 500
                        }
                    gate?.await()
                    throw IOException("HTTP $status for $url")
                },
            )
        viewModel.deviceRegistrar = { com.vayunmathur.madeveloper.domain.DevRegistration("d", "t", "111111") }
        viewModel.transportFactory = { _, _ -> FakeTransport() }
        viewModel.loadHome()

        // First 3 endpoints fail; hasLoaded stays false while the 4th is still running.
        reposGate.complete(Unit)
        testsGate.complete(Unit)
        issuesGate.complete(Unit)
        Thread.sleep(100)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse(viewModel.hasLoaded.value)
        assertTrue(viewModel.state.loading)

        // Once the 4th fails too, hasLoaded flips true, loading clears, and error surfaces.
        prsGate.complete(Unit)
        await("all failures settled") { viewModel.hasLoaded.value && !viewModel.state.loading }
        assertEquals("Content not found.", viewModel.state.error)
    }

    @Test fun catalogLoadsFromFdroidIndex() {
        val viewModel = vm()
        viewModel.loadCatalog()
        await("catalog loaded") { viewModel.state.catalog.isNotEmpty() }
        val entry = viewModel.state.catalog.single()
        assertEquals("Example", entry.name)
        assertEquals("com.example.app", entry.packageName)
        assertEquals(1L, entry.versionCode)
    }

    @Test fun repoBrowsingBranchSwitchAndCommitPaging() {
        val viewModel = vm()
        viewModel.loadRepo("Modern-Apps")
        await("browser open") { viewModel.browser("Modern-Apps") != null }
        val browser = viewModel.browser("Modern-Apps")!!
        assertEquals("main", browser.branch)
        assertEquals(listOf("main", "dev"), browser.branches.map { it.name })
        assertEquals("recent work", browser.commits.single().subject)

        // A fresh first page replaces the recent-commits preview.
        viewModel.loadCommits("Modern-Apps", loadMore = false)
        await("first page") { viewModel.browser("Modern-Apps")!!.commits.size == 30 }
        assertFalse(viewModel.browser("Modern-Apps")!!.commitsExhausted)

        viewModel.loadCommits("Modern-Apps", loadMore = true)
        await("second page appended") { viewModel.browser("Modern-Apps")!!.commits.size == 32 }
        assertTrue(viewModel.browser("Modern-Apps")!!.commitsExhausted)
        // No further page is fetched once exhausted.
        val commitsRequests = synchronized(host.requested) { host.requested.count { it.contains("/commits") } }
        viewModel.loadCommits("Modern-Apps", loadMore = true)
        Thread.sleep(300)
        assertEquals(commitsRequests, synchronized(host.requested) { host.requested.count { it.contains("/commits") } })

        // Branch switch resets path/commits and reloads on the new branch.
        viewModel.selectBranch("Modern-Apps", "dev")
        assertEquals("dev", viewModel.browser("Modern-Apps")!!.branch)
        assertEquals("", viewModel.browser("Modern-Apps")!!.path)

        // Tree navigation is pure state.
        viewModel.navigateTree("Modern-Apps", "src")
        assertEquals("src", viewModel.browser("Modern-Apps")!!.path)
        assertEquals(listOf("src" to "src"), viewModel.browser("Modern-Apps")!!.breadcrumbs)
        viewModel.navigateTree("Modern-Apps", "")
        assertEquals("", viewModel.browser("Modern-Apps")!!.path)

        // Reopening an already-open repo does not refetch its detail.
        val detailRequests = synchronized(host.requested) {
            host.requested.count { it.endsWith("/api/repos/Modern-Apps") }
        }
        viewModel.loadRepo("Modern-Apps")
        assertEquals(detailRequests, synchronized(host.requested) {
            host.requested.count { it.endsWith("/api/repos/Modern-Apps") }
        })

        // Unknown repos have no browser and ignore navigation calls.
        assertNull(viewModel.browser("nope"))
        viewModel.selectBranch("nope", "dev")
        viewModel.navigateTree("nope", "src")
        viewModel.loadCommits("nope", loadMore = false)
    }

    @Test fun branchSwitchDropsStaleFirstPageResponse() {
        // The dev page is held back; the user switches dev -> main before it lands.
        val gated = BranchGatedGitHost(gatedBranch = "dev", gateLoadMore = false)
        val viewModel = MaDevViewModel(app)
        viewModel.repo = GitHostRepository(gated.fetcher)
        viewModel.loadRepo("Modern-Apps")
        await("browser open") { viewModel.browser("Modern-Apps") != null }

        viewModel.selectBranch("Modern-Apps", "dev")
        viewModel.selectBranch("Modern-Apps", "main")
        await("main page loaded") {
            viewModel.browser("Modern-Apps")!!.commits.firstOrNull()?.subject == "on main 0"
        }
        gated.gate.complete(Unit)
        // Give the stale dev response every chance to land.
        Thread.sleep(750)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        val browser = viewModel.browser("Modern-Apps")!!
        assertEquals("main", browser.branch)
        assertTrue(
            browser.commits.all { it.subject.startsWith("on main") },
            "commits of the previous branch leaked onto main: ${browser.commits.map { it.subject }}",
        )
    }

    @Test fun branchSwitchDropsStaleLoadMoreResponse() {
        // The main load-more page is held back; the user switches to dev before it lands.
        val gated = BranchGatedGitHost(gatedBranch = "main", gateLoadMore = true)
        val viewModel = MaDevViewModel(app)
        viewModel.repo = GitHostRepository(gated.fetcher)
        viewModel.loadRepo("Modern-Apps")
        await("browser open") { viewModel.browser("Modern-Apps") != null }
        viewModel.loadCommits("Modern-Apps", loadMore = false)
        await("first page") { viewModel.browser("Modern-Apps")!!.commits.size == 30 }

        viewModel.loadCommits("Modern-Apps", loadMore = true)
        viewModel.selectBranch("Modern-Apps", "dev")
        await("dev page loaded") {
            viewModel.browser("Modern-Apps")!!.commits.firstOrNull()?.subject == "on dev 0"
        }
        gated.gate.complete(Unit)
        Thread.sleep(750)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

        val browser = viewModel.browser("Modern-Apps")!!
        assertEquals("dev", browser.branch)
        assertEquals(30, browser.commits.size)
        assertTrue(
            browser.commits.all { it.subject.startsWith("on dev") },
            "stale main page was appended onto dev: ${browser.commits.map { it.subject }}",
        )
    }

    @Test fun repoLoadFailureSetsRepoError() {
        host.failWith = IOException("HTTP 404 for repo")
        val viewModel = vm()
        viewModel.loadRepo("Modern-Apps")
        await("repo error") { viewModel.state.repoError != null }
        assertEquals("Content not found.", viewModel.state.repoError)
        assertNull(viewModel.browser("Modern-Apps"))
    }

    @Test fun treeAndFileReadsGoThroughRepositoryCaches() = kotlinx.coroutines.test.runTest {
        val viewModel = vm()
        val entries = viewModel.tree("Modern-Apps", "main", "")
        assertEquals(listOf("src", "README.md"), entries.map { it.name })
        val requestsAfterTree = synchronized(host.requested) { host.requested.size }
        viewModel.tree("Modern-Apps", "main", "")
        assertEquals(requestsAfterTree, synchronized(host.requested) { host.requested.size }, "tree reads are cached")
        val file = viewModel.file("Modern-Apps", "main", "src/Main.kt")
        assertTrue(file.content!!.contains("fun main()"))
        viewModel.file("Modern-Apps", "main", "src/Main.kt")
        assertEquals(requestsAfterTree + 1, synchronized(host.requested) { host.requested.size }, "file reads are cached")
    }

    @Test fun shaHelperMatchesMessageDigest() {
        val viewModel = vm()
        val bytes = "hello world".toByteArray()
        val expected = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, viewModel.shaOf(bytes))
        assertFalse(viewModel.canInstall(), "host JVM never holds the install permission")
    }

    @Test fun pairingStoreHoldsOnlyServerIssuedCredentials() {
        val store = PairingStore(app)
        assertNull(store.pairingCode(), "no code exists before server registration")
        assertNull(store.token())
        assertNull(store.deviceId())
        // Holding credentials alone does not mark the device paired; only a
        // live socket does.
        assertFalse(MaDevViewModel(app).state.paired)
        store.saveRegistration("device-9", "token-1", "123456")
        assertEquals("123456", store.pairingCode())
        assertEquals("token-1", store.token())
        assertEquals("device-9", store.deviceId())
        assertEquals("123456", MaDevViewModel(app).state.pairingCode)
        assertFalse(MaDevViewModel(app).state.paired)
        store.clear()
        assertNull(store.token())
        assertNull(store.pairingCode())
    }

    @Test fun pairingStoreRecoversFromCorruptedPreferenceTypes() {
        app.getSharedPreferences("dev_push", android.content.Context.MODE_PRIVATE)
            .edit()
            .putInt("token", 42)
            .putString("pairing_code", "123456")
            .commit()
        val store = PairingStore(app)
        assertNull(store.token(), "corrupted token type must recover as unregistered")
        assertNull(store.pairingCode(), "corrupted prefs must be cleared together")
    }
}

/** The back stack is saved through the Route serializer; every destination must round-trip. */
class MaDevRouteTest {
    @Test fun everyRouteRoundTrips() {
        val json = kotlinx.serialization.json.Json
        val routes: List<com.vayunmathur.madeveloper.Route> = listOf(
            com.vayunmathur.madeveloper.Route.Loading,
            com.vayunmathur.madeveloper.Route.Home,
            com.vayunmathur.madeveloper.Route.Repo("Modern-Apps"),
            com.vayunmathur.madeveloper.Route.Commits("Modern-Apps", "main"),
            com.vayunmathur.madeveloper.Route.Commit("Modern-Apps", "main", "abc123"),
            com.vayunmathur.madeveloper.Route.File("Modern-Apps", "src/Main.kt", "dev"),
            com.vayunmathur.madeveloper.Route.Issues,
            com.vayunmathur.madeveloper.Route.Prs,
            com.vayunmathur.madeveloper.Route.Tests,
            com.vayunmathur.madeveloper.Route.Catalog,
            com.vayunmathur.madeveloper.Route.Push,
        )
        for (route in routes) {
            val encoded = json.encodeToString(com.vayunmathur.madeveloper.Route.serializer(), route)
            assertEquals(route, json.decodeFromString(com.vayunmathur.madeveloper.Route.serializer(), encoded), encoded)
        }
    }
}
