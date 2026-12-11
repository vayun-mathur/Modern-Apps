package com.vayunmathur.web.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.web.MainActivity
import com.vayunmathur.web.data.WebPrefs
import com.vayunmathur.web.domain.ShieldLevel
import com.vayunmathur.web.domain.ShieldsSettings
import com.vayunmathur.web.intents.parseMainIntent
import com.vayunmathur.web.intents.parsePwaIntent
import com.vayunmathur.web.ui.BrowserChrome
import com.vayunmathur.web.ui.PermissionPromptSheet
import com.vayunmathur.web.ui.ShieldsContent
import com.vayunmathur.web.ui.components.TabTile
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WebAuditHardeningTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @AfterTest
    fun tearDown() {
        context
            .getSharedPreferences(WebPrefs.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun parseMainIntentValidatesWindowIdAndRejectsNonWebSchemes() {
        val traversal =
            Intent(Intent.ACTION_VIEW, Uri.parse("javascript:alert(1)")).apply {
                putExtra(MainActivity.EXTRA_WINDOW_ID, "../../etc/passwd")
                putExtra(MainActivity.EXTRA_INCOGNITO, true)
            }
        val parsed = parseMainIntent(traversal)
        assertEquals(WebViewModel.DEFAULT_WINDOW_ID, parsed.windowId)
        assertTrue(parsed.incognito)
        assertNull(parsed.externalUrl)

        val valid =
            Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_TEXT, "Check this out https://example.org/docs")
                putExtra(MainActivity.EXTRA_WINDOW_ID, "win_123-abc")
            }
        val parsedValid = parseMainIntent(valid)
        assertEquals("win_123-abc", parsedValid.windowId)
        assertEquals("https://example.org/docs", parsedValid.externalUrl)
    }

    @Test
    fun parsePwaIntentRejectsNonWebUrlsAndSanitizesTitle() {
        val bad =
            Intent(Intent.ACTION_VIEW, Uri.parse("file:///etc/hosts")).apply {
                putExtra(PwaActivity.EXTRA_URL, "javascript:alert(1)")
            }
        assertNull(parsePwaIntent(bad))

        val good =
            Intent(Intent.ACTION_VIEW).apply {
                putExtra(PwaActivity.EXTRA_URL, "https://app.example.com/start")
                putExtra(PwaActivity.EXTRA_TITLE, "  My\nApp\u0007  ")
            }
        val parsed = parsePwaIntent(good)
        assertNotNull(parsed)
        assertEquals("https://app.example.com/start", parsed.url)
        assertEquals("MyApp", parsed.title)
    }

    @Test
    fun webPrefsRecoversPerKeyFromCorruptTypesAndMalformedTabsJson() {
        val sp = context.getSharedPreferences(WebPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        sp
            .edit()
            .putString(WebPrefs.KEY_SAVED_TABS, "{not-valid-json")
            .putInt(WebPrefs.KEY_JS_ENABLED, 99)
            .putInt(WebPrefs.KEY_SEARCH_ENGINE, 42)
            .putBoolean(WebPrefs.KEY_DESKTOP_MODE, true)
            .commit()

        val snapshot =
            WebPrefs.readSnapshot(
                context = context,
                savedTabsKey = WebPrefs.KEY_SAVED_TABS,
                activeTabKey = WebPrefs.KEY_ACTIVE_TAB,
                incognito = false,
            )
        assertTrue(snapshot.savedTabs.isEmpty())
        assertTrue(snapshot.jsEnabled)
        assertNull(snapshot.searchEngineName)
        assertTrue(snapshot.desktopMode)
    }

    @Test
    fun webPrefsPruneClosedWindowsRetainsOnlyLiveTabIds() {
        WebPrefs.writeTabs(
            context,
            "${WebPrefs.KEY_SAVED_TABS}_live1",
            "${WebPrefs.KEY_ACTIVE_TAB}_live1",
            listOf(BrowserTab(id = "t-live", url = "https://live.example")),
            "t-live",
        )
        WebPrefs.writeTabs(
            context,
            "${WebPrefs.KEY_SAVED_TABS}_dead1",
            "${WebPrefs.KEY_ACTIVE_TAB}_dead1",
            listOf(BrowserTab(id = "t-dead", url = "https://dead.example")),
            "t-dead",
        )
        val retained = WebPrefs.pruneClosedWindows(context, setOf("live1"))
        assertTrue("t-live" in retained)
        assertFalse("t-dead" in retained)
        assertFalse(WebPrefs.hasSavedTabs(context, "${WebPrefs.KEY_SAVED_TABS}_dead1"))
    }

    @Test
    fun openExternalUriBlocksSelfTargetedIntentPackage() {
        var launched = false
        val wrapper =
            object : ContextWrapper(context) {
                override fun startActivity(intent: Intent) {
                    launched = true
                }
            }
        val selfIntent = "intent://open#Intent;scheme=https;package=${context.packageName};end"
        assertFalse(openExternalUri(wrapper, selfIntent) {})
        assertFalse(launched)
    }

    @Test
    fun launchNewWebWindowHandlesMissingOrRefusedActivityGracefully() {
        val noAppCtx =
            object : ContextWrapper(context) {
                override fun startActivity(intent: Intent): Unit = throw ActivityNotFoundException("missing")
            }
        launchNewWebWindow(noAppCtx, incognito = false)

        val deniedCtx =
            object : ContextWrapper(context) {
                override fun startActivity(intent: Intent): Unit = throw SecurityException("refused")
            }
        launchNewWebWindow(deniedCtx, incognito = true)
    }

    @Test
    fun browserChromeAndTabTileExposeAccessibilityRolesAndDescriptions() {
        rule.setContent {
            BrowserChrome(
                omniboxText = "https://example.com",
                tabCount = 2,
                onOmniboxClick = {},
                onTabSwitcherClick = {},
                onMenuClick = {},
            ) { padding -> Box(Modifier.padding(padding)) }
        }
        rule.waitForIdle()
        rule
            .onNodeWithContentDescription("2 open tabs, switch tabs")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        rule
            .onNodeWithContentDescription("Address bar: https://example.com")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
    }

    @Test
    fun tabTileMarksActiveSelectionAndNamesCloseAction() {
        var closed = false
        rule.setContent {
            TabTile(
                tab = BrowserTab(id = "1", url = "https://example.com", title = "Docs"),
                isActive = true,
                thumbnail = null,
                favicon = null,
                onSwitch = {},
                onClose = { closed = true },
            )
        }
        rule.waitForIdle()
        rule.onNodeWithText("Docs").assertIsSelected()
        rule.onNodeWithContentDescription("Close tab Docs").performClick()
        rule.waitForIdle()
        assertTrue(closed)
    }

    @Test
    fun shieldsContentAndPermissionSheetExposeMergedToggleAndRadioSemantics() {
        var updated: ShieldsSettings? = null
        rule.setContent {
            ShieldsContent(
                global = ShieldsSettings.AGGRESSIVE_DEFAULTS,
                overrides = emptyList(),
                onNavigateBack = {},
                onUpdateGlobal = { updated = it },
            )
        }
        rule.waitForIdle()
        rule
            .onNodeWithText("Standard")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
            .performClick()
        rule.waitForIdle()
        assertEquals(ShieldLevel.STANDARD, updated?.level)

        rule
            .onNodeWithText("Block ads and trackers")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            .performClick()
        rule.waitForIdle()
        assertEquals(false, updated?.blockTrackers)
    }

    @Test
    fun permissionPromptSheetExposesCheckboxRowSemantics() {
        var granted: List<SitePermissionType>? = null
        rule.setContent {
            PermissionPromptSheet(
                origin = "https://meet.example",
                types = listOf(SitePermissionType.CAMERA, SitePermissionType.MICROPHONE),
                onGrant = { granted = it },
                onDeny = {},
            )
        }
        rule.waitForIdle()
        rule
            .onNodeWithText("Camera")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
            .performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Allow").performClick()
        rule.waitForIdle()
        assertEquals(listOf(SitePermissionType.MICROPHONE), granted)
    }
}
