package com.vayunmathur.uniflix.ui

import android.app.Instrumentation
import android.app.UiAutomation
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.vayunmathur.uniflix.data.AddonEntity
import com.vayunmathur.uniflix.data.AddonPrefs
import com.vayunmathur.uniflix.data.CachedBrowsePage
import com.vayunmathur.uniflix.data.CachedHomeCatalog
import com.vayunmathur.uniflix.data.CatalogDiskCache
import com.vayunmathur.uniflix.data.ContinueWatchingEntry
import com.vayunmathur.uniflix.data.UniflixRepository
import com.vayunmathur.uniflix.data.UserList
import com.vayunmathur.uniflix.data.UserListItem
import com.vayunmathur.uniflix.data.fakeHttpResponse
import com.vayunmathur.uniflix.data.uniflixTransport
import com.vayunmathur.uniflix.data.watchKey
import com.vayunmathur.uniflix.domain.AddonKind
import com.vayunmathur.uniflix.domain.MediaItem
import com.vayunmathur.uniflix.domain.MediaType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import java.io.IOException
import kotlin.math.abs

/**
 * Shared deterministic E2E harness for `:uniflix` instrumentation tests.
 *
 * Uses UiDevice text/semantics polling (no Compose Espresso idle-sync, which
 * reflects on removed InputManager APIs on current Android releases), fixed
 * deterministic fixtures, `SystemClock.uptimeMillis()` wait deadlines, and the
 * module's `uniflixTransport` seam so every test runs offline-reliably on a
 * headless `Medium_Phone` emulator.
 */
internal object UniflixE2eHarness {
    const val TIMEOUT_MS = 20_000L
    const val SHORT_MS = 5_000L
    const val GATE_MS = 5_000L
    const val EDIT_TEXT_CLASS = "android.widget.EditText"
    const val GATE_TITLE = "Grant Required Permissions"

    // Fixed deterministic epoch (2026-01-17T12:00:00Z); never reads wall clock.
    const val FIXED_EPOCH_MS = 1_768_651_200_000L

    // Bottom navigation tabs & chrome strings.
    const val APP_NAME = "Uniflix"
    const val HOME_TAB = "Home"
    const val MOVIES_TAB = "Movies"
    const val SERIES_TAB = "Series"
    const val LISTS_TAB = "Lists"
    const val HISTORY_TAB = "History"
    const val SEARCH_DESC = "Search"
    const val ADDONS_DESC = "Stream addons"

    // Deterministic catalog items (posterPath/backdropPath null => zero artwork HTTP).
    const val MOVIE_ORBITAL_ID = 101
    const val MOVIE_ORBITAL_TITLE = "Orbital Drift"
    const val MOVIE_SOLAR_ID = 102
    const val MOVIE_SOLAR_TITLE = "Solar Horizon"
    const val MOVIE_NEBULA_ID = 103
    const val MOVIE_NEBULA_TITLE = "Nebula Rising"
    const val MOVIE_REC_ID = 104
    const val MOVIE_REC_TITLE = "Lunar Echo"
    const val MOVIE_RESUME_ID = 105
    const val MOVIE_RESUME_TITLE = "Resume Odyssey"

    const val TV_STARLIGHT_ID = 201
    const val TV_STARLIGHT_TITLE = "Starlight Precinct"
    const val TV_HARBOR_ID = 202
    const val TV_HARBOR_TITLE = "Deep Harbor"
    const val TV_NEBULA_ID = 203
    const val TV_NEBULA_TITLE = "Nebula Chronicles"

    const val PERSON_NEBULA_NAME = "Nebula Actor"

    val ORBITAL_ITEM =
        MediaItem(
            tmdbId = MOVIE_ORBITAL_ID,
            mediaType = MediaType.MOVIE,
            title = MOVIE_ORBITAL_TITLE,
            year = 2024,
            overview = "A lone navigator charts an uncharted drift lane.",
        )
    val SOLAR_ITEM =
        MediaItem(
            tmdbId = MOVIE_SOLAR_ID,
            mediaType = MediaType.MOVIE,
            title = MOVIE_SOLAR_TITLE,
            year = 2023,
        )
    val STARLIGHT_ITEM =
        MediaItem(
            tmdbId = TV_STARLIGHT_ID,
            mediaType = MediaType.TV,
            title = TV_STARLIGHT_TITLE,
            year = 2024,
        )
    val HARBOR_ITEM =
        MediaItem(
            tmdbId = TV_HARBOR_ID,
            mediaType = MediaType.TV,
            title = TV_HARBOR_TITLE,
            year = 2022,
        )

    // Deterministic addon fixtures.
    const val ALPHA_BASE_URL = "https://alpha.example.test"
    const val ALPHA_MANIFEST_URL = "$ALPHA_BASE_URL/manifest.json"
    const val ALPHA_ADDON_ID = "com.example.alpha"
    const val ALPHA_NAME = "Alpha Streams"
    const val ALPHA_VERSION = "1.2.0"
    const val ALPHA_UPDATED_VERSION = "1.3.0"

    const val BETA_ADDON_ID = "com.example.beta"
    const val BETA_NAME = "Beta Plugin"
    const val BETA_VERSION = "2.1.0"
    const val BETA_SECRET_USER = "viewer@example.test"
    const val BETA_SECRET_COOKIE = "secret-cookie-1234"
    const val BETA_SECRET_PASSWORD = "hunter2password"
    const val BETA_LAST_ERROR = "HTTP 401 cookie $BETA_SECRET_COOKIE for $BETA_SECRET_USER"

    val BETA_JS_SOURCE =
        """
        // @uniflix-plugin id=$BETA_ADDON_ID name="$BETA_NAME" version=$BETA_VERSION
        function servers() { return JSON.stringify(["Primary"]); }
        function probe(cfg) {
            return JSON.stringify({ ok: true, stage: "probe", detail: "offline ok" });
        }
        function login(cfg) {
            if (!cfg.username || !cfg.password) throw new Error("Missing credentials");
            return JSON.stringify({ cookie: "fresh-session-9876" });
        }
        function resolve(args) {
            return JSON.stringify({ streamUrl: "https://cdn.example.test/v.m3u8", title: "HD" });
        }
        """.trimIndent()

    const val NETFLIX_ADDON_ID = "com.example.netflix"
    const val NETFLIX_NAME = "Netflix Plugin"
    const val NETFLIX_VERSION = "1.0.0"

    val NETFLIX_JS_SOURCE =
        """
        // @uniflix-plugin id=$NETFLIX_ADDON_ID name="$NETFLIX_NAME" version=$NETFLIX_VERSION
        function servers() { return JSON.stringify(["Netflix"]); }
        function resolve(args) { return JSON.stringify({}); }
        """.trimIndent()

    private val FIXTURE_TMDB_IDS =
        listOf(
            MOVIE_ORBITAL_ID,
            MOVIE_SOLAR_ID,
            MOVIE_NEBULA_ID,
            MOVIE_REC_ID,
            MOVIE_RESUME_ID,
            TV_STARLIGHT_ID,
            TV_HARBOR_ID,
            TV_NEBULA_ID,
        )

    private val SPECIAL_ACCESS_COMMANDS =
        arrayOf(
            "appops set %s SCHEDULE_EXACT_ALARM allow",
            "appops set %s USE_FULL_SCREEN_INTENT allow",
        )

    fun instrumentation(): Instrumentation = InstrumentationRegistry.getInstrumentation()

    fun targetContext(): Context = instrumentation().targetContext

    fun packageName(): String = targetContext().packageName

    /** Clears Room tables, DataStore prefs, catalog disk cache, and sets offline transport. */
    fun resetState(context: Context = targetContext()) {
        installOfflineTransport()
        CatalogDiskCache(context).clear()
        runBlocking {
            val repo = UniflixRepository.get(context)
            repo.addons.first().forEach { repo.deleteAddon(it.dbId) }
            repo.userLists.first().forEach { repo.deleteList(it) }
            repo.continueWatching.first().forEach { repo.clearPosition(it.key) }
            repo.watchlist.first().forEach { repo.removeWatchlist(it.key) }
            for (tmdbId in FIXTURE_TMDB_IDS) {
                repo.notesFor(tmdbId, "movie").first().forEach { repo.deleteNote(it) }
                repo.notesFor(tmdbId, "tv").first().forEach { repo.deleteNote(it) }
            }
            val prefs = AddonPrefs(context)
            prefs.setDefaultAddonDbId(null)
            prefs.setSubtitleLanguage(null)
            prefs.setAudioLanguage(null)
        }
    }

    fun clearTransport() {
        uniflixTransport = null
    }

    /** Every HTTP request fails immediately offline without touching DNS or network. */
    fun installOfflineTransport() {
        uniflixTransport = { url -> fakeHttpResponse(503, "{}", url) }
    }

    /**
     * Installs deterministic offline responses for TMDB catalog/search/detail
     * endpoints and the Alpha Streams Stremio manifest.
     */
    fun installCatalogAndAddonTransport(alphaVersion: String = ALPHA_VERSION) {
        val alphaManifestJson =
            """
            {
              "id": "$ALPHA_ADDON_ID",
              "name": "$ALPHA_NAME",
              "version": "$alphaVersion",
              "resources": ["stream"],
              "types": ["movie", "series"]
            }
            """.trimIndent()
        val movieOrbitalJson =
            """
            {
              "id": $MOVIE_ORBITAL_ID,
              "title": "$MOVIE_ORBITAL_TITLE",
              "release_date": "2024-06-14",
              "overview": "A lone navigator charts an uncharted drift lane.",
              "runtime": 118,
              "vote_average": 8.4
            }
            """.trimIndent()
        val movieNebulaJson =
            """
            {
              "id": $MOVIE_NEBULA_ID,
              "title": "$MOVIE_NEBULA_TITLE",
              "release_date": "2025-02-11",
              "overview": "An observatory crew intercepts a deep-space signal.",
              "runtime": 124,
              "vote_average": 8.1
            }
            """.trimIndent()
        val recsJson =
            """
            {
              "results": [
                {
                  "id": $MOVIE_REC_ID,
                  "media_type": "movie",
                  "title": "$MOVIE_REC_TITLE",
                  "release_date": "2023-09-20",
                  "vote_average": 7.9
                }
              ]
            }
            """.trimIndent()
        val tvStarlightJson =
            """
            {
              "id": $TV_STARLIGHT_ID,
              "name": "$TV_STARLIGHT_TITLE",
              "first_air_date": "2024-01-19",
              "overview": "Detectives patrol an orbital station.",
              "vote_average": 8.6,
              "seasons": [
                {"season_number": 0, "name": "Specials", "episode_count": 1},
                {"season_number": 1, "name": "Season 1", "episode_count": 2}
              ]
            }
            """.trimIndent()
        val season1Json =
            """
            {
              "episodes": [
                {"episode_number": 1, "name": "Pilot", "overview": "First watch on deck."},
                {"episode_number": 2, "name": "Orbit", "overview": "A signal goes dark."}
              ]
            }
            """.trimIndent()
        val season0Json =
            """
            {
              "episodes": [
                {"episode_number": 1, "name": "Making Of", "overview": "Behind the scenes."}
              ]
            }
            """.trimIndent()
        val searchNebulaJson =
            """
            {
              "page": 1,
              "total_pages": 1,
              "results": [
                {
                  "id": $MOVIE_NEBULA_ID,
                  "media_type": "movie",
                  "title": "$MOVIE_NEBULA_TITLE",
                  "release_date": "2025-02-11"
                },
                {
                  "id": $TV_NEBULA_ID,
                  "media_type": "tv",
                  "name": "$TV_NEBULA_TITLE",
                  "first_air_date": "2024-08-05"
                },
                {
                  "id": 999,
                  "media_type": "person",
                  "name": "$PERSON_NEBULA_NAME"
                }
              ]
            }
            """.trimIndent()
        val emptyResultsJson = """{"page":1,"total_pages":1,"results":[]}"""

        uniflixTransport = { url ->
            when {
                url.contains("static.maproj.org") -> fakeHttpResponse(404, "{}", url)
                url == ALPHA_MANIFEST_URL -> fakeHttpResponse(200, alphaManifestJson, url)
                url.contains("/movie/$MOVIE_ORBITAL_ID/recommendations") -> fakeHttpResponse(200, recsJson, url)
                url.contains("/movie/$MOVIE_NEBULA_ID/recommendations") -> fakeHttpResponse(200, emptyResultsJson, url)
                url.contains("/movie/$MOVIE_ORBITAL_ID") -> fakeHttpResponse(200, movieOrbitalJson, url)
                url.contains("/movie/$MOVIE_NEBULA_ID") -> fakeHttpResponse(200, movieNebulaJson, url)
                url.contains("/tv/$TV_STARLIGHT_ID/season/0") -> fakeHttpResponse(200, season0Json, url)
                url.contains("/tv/$TV_STARLIGHT_ID/season/1") -> fakeHttpResponse(200, season1Json, url)
                url.contains("/tv/$TV_STARLIGHT_ID") -> fakeHttpResponse(200, tvStarlightJson, url)
                url.contains("/search?query=Nebula") -> fakeHttpResponse(200, searchNebulaJson, url)
                url.contains("/search?query=") -> fakeHttpResponse(200, emptyResultsJson, url)
                else -> fakeHttpResponse(404, "{}", url)
            }
        }
    }

    fun seedHomeDiskCache(context: Context = targetContext()) {
        CatalogDiskCache(context).writeHome(
            CachedHomeCatalog(
                trendingMovies = listOf(ORBITAL_ITEM),
                trendingTv = listOf(STARLIGHT_ITEM),
                topMovies = listOf(SOLAR_ITEM),
                topTv = listOf(HARBOR_ITEM),
            ),
        )
    }

    fun seedBrowseMoviesDiskCache(context: Context = targetContext()) {
        CatalogDiskCache(context).writeBrowseMovies(
            CachedBrowsePage(items = listOf(ORBITAL_ITEM, SOLAR_ITEM), totalPages = 1),
        )
    }

    fun seedBrowseTvDiskCache(context: Context = targetContext()) {
        CatalogDiskCache(context).writeBrowseTv(
            CachedBrowsePage(items = listOf(STARLIGHT_ITEM, HARBOR_ITEM), totalPages = 1),
        )
    }

    fun seedContinueWatching(
        title: String = MOVIE_RESUME_TITLE,
        tmdbId: Int = MOVIE_RESUME_ID,
        context: Context = targetContext(),
    ) {
        runBlocking {
            UniflixRepository.get(context).savePosition(
                ContinueWatchingEntry(
                    key = watchKey(tmdbId, "movie"),
                    tmdbId = tmdbId,
                    mediaType = "movie",
                    title = title,
                    posterPath = null,
                    season = 0,
                    episode = 0,
                    positionMs = 42_000L,
                    durationMs = 120_000L,
                    updatedAt = FIXED_EPOCH_MS,
                ),
            )
        }
    }

    fun seedUserListWithItem(
        listName: String = "Curated Picks",
        item: MediaItem = ORBITAL_ITEM,
        context: Context = targetContext(),
    ): Long =
        runBlocking {
            val repo = UniflixRepository.get(context)
            val listId = repo.upsertList(UserList(name = listName, createdAt = FIXED_EPOCH_MS))
            repo.upsertListItem(
                UserListItem(
                    listId = listId,
                    tmdbId = item.tmdbId,
                    mediaType = item.mediaType.name.lowercase(),
                    title = item.title,
                    posterPath = item.posterPath,
                    position = 0,
                ),
            )
            listId
        }

    fun seedUrlAddon(
        priority: Int = 0,
        lastError: String? = null,
        context: Context = targetContext(),
    ): Long =
        runBlocking {
            UniflixRepository.get(context).upsertAddon(
                AddonEntity(
                    manifestUrl = ALPHA_MANIFEST_URL,
                    baseUrl = ALPHA_BASE_URL,
                    addonId = ALPHA_ADDON_ID,
                    name = ALPHA_NAME,
                    version = ALPHA_VERSION,
                    enabled = true,
                    priority = priority,
                    configJson = "{}",
                    lastError = lastError,
                    updatedAt = FIXED_EPOCH_MS,
                    kind = AddonKind.HTTP,
                ),
            )
        }

    fun seedJsAddon(
        priority: Int = 1,
        signedIn: Boolean = true,
        lastError: String? = BETA_LAST_ERROR,
        context: Context = targetContext(),
    ): Long =
        runBlocking {
            val configJson =
                if (signedIn) {
                    """{"username":"$BETA_SECRET_USER","cookie":"$BETA_SECRET_COOKIE"}"""
                } else {
                    """{"username":"$BETA_SECRET_USER"}"""
                }
            UniflixRepository.get(context).upsertAddon(
                AddonEntity(
                    manifestUrl = "js:$BETA_ADDON_ID",
                    baseUrl = "",
                    addonId = BETA_ADDON_ID,
                    name = BETA_NAME,
                    version = BETA_VERSION,
                    enabled = true,
                    priority = priority,
                    configJson = configJson,
                    lastError = lastError,
                    updatedAt = FIXED_EPOCH_MS,
                    kind = AddonKind.JS,
                    jsSource = BETA_JS_SOURCE,
                ),
            )
        }

    fun seedNetflixJsAddon(
        priority: Int = 2,
        context: Context = targetContext(),
    ): Long =
        runBlocking {
            UniflixRepository.get(context).upsertAddon(
                AddonEntity(
                    manifestUrl = "js:$NETFLIX_ADDON_ID",
                    baseUrl = "",
                    addonId = NETFLIX_ADDON_ID,
                    name = NETFLIX_NAME,
                    version = NETFLIX_VERSION,
                    enabled = true,
                    priority = priority,
                    configJson = "{}",
                    lastError = null,
                    updatedAt = FIXED_EPOCH_MS,
                    kind = AddonKind.JS,
                    jsSource = NETFLIX_JS_SOURCE,
                ),
            )
        }

    fun launchApp(): UiDevice {
        val inst = instrumentation()
        val device = UiDevice.getInstance(inst)
        val ctx = inst.targetContext
        val pkg = ctx.packageName
        grantAll(inst.uiAutomation, ctx.packageManager, pkg)
        val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
        assertNotNull("no launcher intent for $pkg", intent)
        intent!!.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        assertNull(
            "permission gate is showing; grants did not clear it",
            device.wait(Until.findObject(By.text(GATE_TITLE)), GATE_MS),
        )
        waitText(device, APP_NAME)
        waitText(device, MOVIES_TAB)
        return device
    }

    fun grantAll(
        uiAutomation: UiAutomation,
        packageManager: PackageManager,
        pkg: String,
    ) {
        val info =
            try {
                packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            } catch (e: PackageManager.NameNotFoundException) {
                throw AssertionError("package $pkg not installed", e)
            }
        for (permission in info.requestedPermissions.orEmpty()) {
            try {
                uiAutomation.executeShellCommand("pm grant $pkg $permission").close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
        for (command in SPECIAL_ACCESS_COMMANDS) {
            try {
                uiAutomation.executeShellCommand(command.format(pkg)).close()
            } catch (_: SecurityException) {
            } catch (_: IOException) {
            }
        }
    }

    fun clearAccessibilityCache() {
        runCatching { instrumentation().uiAutomation.clearCache() }
    }

    fun waitForObject(
        device: UiDevice,
        selector: BySelector,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2? {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (true) {
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
            if (SystemClock.uptimeMillis() >= deadline) return null
            SystemClock.sleep(150L)
        }
    }

    fun waitUntil(
        timeoutMs: Long = TIMEOUT_MS,
        message: String = "condition timed out",
        pollMs: Long = 150L,
        condition: () -> Boolean,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (condition()) return
            SystemClock.sleep(pollMs)
        }
        clearAccessibilityCache()
        assertTrue(message, condition())
    }

    fun waitText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(device, By.text(text), timeoutMs)
        assertNotNull("never appeared (text): $text", obj)
        return obj!!
    }

    fun waitTextContains(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(device, By.textContains(text), timeoutMs)
        assertNotNull("never appeared (textContains): $text", obj)
        return obj!!
    }

    fun waitDesc(
        device: UiDevice,
        desc: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val obj = waitForObject(device, By.pkg(packageName()).desc(desc), timeoutMs)
        assertNotNull("never appeared (desc): $desc", obj)
        return obj!!
    }

    fun findButtonByText(
        device: UiDevice,
        text: String,
    ): UiObject2? =
        try {
            clearAccessibilityCache()
            val pkg = packageName()
            val containers =
                device.findObjects(By.pkg(pkg).clickable(true).hasDescendant(By.text(text))).orEmpty()
            containers.minByOrNull { node ->
                val b = node.visibleBounds
                b.width().toLong() * b.height().toLong()
            } ?: device.findObject(By.pkg(pkg).text(text).clickable(true))
                ?: device.findObject(By.pkg(pkg).text(text))?.let { label ->
                    label.parent ?: label
                }
        } catch (_: StaleObjectException) {
            null
        }

    fun waitButtonByText(
        device: UiDevice,
        text: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): UiObject2 {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            findButtonByText(device, text)?.let { return it }
            SystemClock.sleep(150L)
        }
        val label = waitText(device, text, SHORT_MS)
        return label.parent ?: label
    }

    fun scrollToButtonByText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        scrollToText(device, text, maxSwipes)
        return waitButtonByText(device, text)
    }

    fun waitGone(
        device: UiDevice,
        selector: BySelector,
        label: String,
        timeoutMs: Long = TIMEOUT_MS,
    ) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            if (device.findObject(selector) == null) return
            SystemClock.sleep(150L)
        }
        clearAccessibilityCache()
        assertTrue("never disappeared: $label", device.findObject(selector) == null)
    }

    fun waitAnyTextContains(
        device: UiDevice,
        vararg texts: String,
        timeoutMs: Long = TIMEOUT_MS,
    ): String {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            for (text in texts) {
                if (device.findObject(By.textContains(text)) != null) return text
            }
            SystemClock.sleep(200L)
        }
        throw AssertionError("none appeared: ${texts.joinToString()}")
    }

    fun scrollToSelector(
        device: UiDevice,
        selector: BySelector,
        label: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        clearAccessibilityCache()
        device.findObject(selector)?.let { return it }
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.72f).toInt()
        val endY = (device.displayHeight * 0.28f).toInt()
        repeat(maxSwipes) {
            device.swipe(x, startY, x, endY, 40)
            device.waitForIdle(1_000L)
            SystemClock.sleep(250L)
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
        }
        repeat(maxSwipes) {
            device.swipe(x, endY, x, startY, 40)
            device.waitForIdle(1_000L)
            SystemClock.sleep(250L)
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
        }
        val found = waitForObject(device, selector, SHORT_MS)
        assertNotNull("never appeared after scrolling: $label", found)
        return found!!
    }

    fun scrollToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 = scrollToSelector(device, By.text(text), "text=$text", maxSwipes)

    fun scrollToTextContains(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 = scrollToSelector(device, By.textContains(text), "textContains=$text", maxSwipes)

    fun scrollUpToSelector(
        device: UiDevice,
        selector: BySelector,
        label: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        clearAccessibilityCache()
        device.findObject(selector)?.let { return it }
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.28f).toInt()
        val endY = (device.displayHeight * 0.72f).toInt()
        repeat(maxSwipes) {
            device.swipe(x, startY, x, endY, 40)
            device.waitForIdle(1_000L)
            SystemClock.sleep(250L)
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
        }
        repeat(maxSwipes) {
            device.swipe(x, endY, x, startY, 40)
            device.waitForIdle(1_000L)
            SystemClock.sleep(250L)
            clearAccessibilityCache()
            device.findObject(selector)?.let { return it }
        }
        val found = waitForObject(device, selector, SHORT_MS)
        assertNotNull("never appeared after scrolling up: $label", found)
        return found!!
    }

    fun scrollUpToText(
        device: UiDevice,
        text: String,
        maxSwipes: Int = 8,
    ): UiObject2 = scrollUpToSelector(device, By.text(text), "text=$text", maxSwipes)

    fun clickText(
        device: UiDevice,
        text: String,
    ) {
        repeat(2) { attempt ->
            try {
                val obj = waitText(device, text)
                val target = findButtonByText(device, text) ?: obj
                clickCenter(device, target)
                return
            } catch (e: StaleObjectException) {
                if (attempt == 1) throw e
                SystemClock.sleep(150L)
            }
        }
    }

    fun clickTextContains(
        device: UiDevice,
        text: String,
    ) {
        repeat(2) { attempt ->
            try {
                val obj = waitTextContains(device, text)
                clickCenter(device, obj)
                return
            } catch (e: StaleObjectException) {
                if (attempt == 1) throw e
                SystemClock.sleep(150L)
            }
        }
    }

    fun clickDesc(
        device: UiDevice,
        desc: String,
    ) {
        repeat(2) { attempt ->
            try {
                val obj = waitDesc(device, desc)
                clickCenter(device, obj)
                return
            } catch (e: StaleObjectException) {
                if (attempt == 1) throw e
                SystemClock.sleep(150L)
            }
        }
    }

    fun clickCenter(
        device: UiDevice,
        obj: UiObject2,
    ) {
        val bounds = obj.visibleBounds
        device.click(bounds.centerX(), bounds.centerY())
        device.waitForIdle(1_000L)
        SystemClock.sleep(150L)
    }

    /** Finds all objects matching [selector] and clicks the one vertically closest to [anchor]. */
    fun clickNearestToAnchor(
        device: UiDevice,
        selector: BySelector,
        anchor: UiObject2,
        label: String,
    ) {
        val anchorY = anchor.visibleBounds.centerY()
        var best: UiObject2? = null
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        while (SystemClock.uptimeMillis() < deadline && best == null) {
            clearAccessibilityCache()
            val candidates = device.findObjects(selector).orEmpty()
            best = candidates.minByOrNull { abs(it.visibleBounds.centerY() - anchorY) }
            if (best == null) SystemClock.sleep(150L)
        }
        assertNotNull("no candidate matched near anchor for $label", best)
        clickCenter(device, best!!)
    }

    fun findEditTexts(device: UiDevice): List<UiObject2> {
        val deadline = SystemClock.uptimeMillis() + TIMEOUT_MS
        var fields: List<UiObject2> = emptyList()
        while (SystemClock.uptimeMillis() < deadline) {
            clearAccessibilityCache()
            fields = device.findObjects(By.clazz(EDIT_TEXT_CLASS)).orEmpty()
            if (fields.isNotEmpty()) return fields
            SystemClock.sleep(150L)
        }
        assertTrue("no edit field appeared", fields.isNotEmpty())
        return fields
    }

    fun fillFirstField(
        device: UiDevice,
        value: String,
    ) {
        val field = findEditTexts(device).first()
        setFieldText(device, field, value)
    }

    /** Finds the `EditText` belonging to a Compose `OutlinedTextField` labelled [labelText]. */
    fun fillFieldForLabel(
        device: UiDevice,
        labelText: String,
        value: String,
    ) {
        val label = scrollToFieldLabel(device, labelText)
        val target =
            if (label.className == EDIT_TEXT_CLASS) {
                label
            } else {
                val labelY = label.visibleBounds.centerY()
                val fields = findEditTexts(device)
                fields.firstOrNull { labelY in it.visibleBounds.top..it.visibleBounds.bottom }
                    ?: fields.minByOrNull { abs(it.visibleBounds.centerY() - labelY) }
                    ?: error("no EditText found for label $labelText")
            }
        setFieldText(device, target, value)
    }

    private fun findFieldLabel(
        device: UiDevice,
        labelText: String,
    ): UiObject2? {
        clearAccessibilityCache()
        return device.findObject(By.text(labelText))
            ?: device.findObject(By.hint(labelText))
            ?: device.findObjects(By.clazz(EDIT_TEXT_CLASS)).orEmpty().firstOrNull { field ->
                runCatching { field.hint == labelText || field.text == labelText }.getOrDefault(false)
            }
    }

    private fun scrollToFieldLabel(
        device: UiDevice,
        labelText: String,
        maxSwipes: Int = 8,
    ): UiObject2 {
        findFieldLabel(device, labelText)?.let { return it }
        val x = device.displayWidth / 2
        val startY = (device.displayHeight * 0.72f).toInt()
        val endY = (device.displayHeight * 0.28f).toInt()
        repeat(maxSwipes) {
            device.swipe(x, startY, x, endY, 40)
            device.waitForIdle(1_000L)
            SystemClock.sleep(250L)
            findFieldLabel(device, labelText)?.let { return it }
        }
        repeat(maxSwipes) {
            device.swipe(x, endY, x, startY, 40)
            device.waitForIdle(1_000L)
            SystemClock.sleep(250L)
            findFieldLabel(device, labelText)?.let { return it }
        }
        val found = findFieldLabel(device, labelText)
        assertNotNull("never appeared after scrolling for field label: $labelText", found)
        return found!!
    }

    fun setFieldText(
        device: UiDevice,
        field: UiObject2,
        value: String,
    ) {
        clickCenter(device, field)
        if (value.isEmpty()) field.clear() else field.setText(value)
        device.waitForIdle(1_000L)
        dismissImeIfShown(device)
    }

    fun dismissImeIfShown(device: UiDevice) {
        val shown =
            runCatching {
                device.executeShellCommand("dumpsys input_method").contains("mInputShown=true")
            }.getOrDefault(false)
        if (shown) {
            device.pressBack()
            device.waitForIdle(1_000L)
        }
    }

    /** Reads the primary clipboard text on the main thread (foreground app focus). */
    fun readClipboardText(context: Context = targetContext()): String? {
        var text: String? = null
        instrumentation().runOnMainSync {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            text =
                cm
                    ?.primaryClip
                    ?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)
                    ?.coerceToText(context)
                    ?.toString()
        }
        return text
    }
}
