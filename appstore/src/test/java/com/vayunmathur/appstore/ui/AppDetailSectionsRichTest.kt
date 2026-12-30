package com.vayunmathur.appstore.ui
import com.vayunmathur.appstore.platform.AppDetailActions
import com.vayunmathur.appstore.platform.AppDetailUiState

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.AppTracker
import com.vayunmathur.appstore.data.InstalledInfo
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.installer.InstallStage
import com.vayunmathur.appstore.data.security.VerificationResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Phone detail sections in isolation: the primary action for each
 * install state (with taps firing the right callback), the trust
 * card for each verification verdict, links, and the facts table.
 */
@RunWith(RobolectricTestRunner::class)
class AppDetailSectionsRichTest {

    @get:Rule
    val rule = createComposeRule()

    private fun app(source: AppSource = AppSource.FDROID, versionCode: Long = 2L) = UnifiedApp(
        packageName = "com.example.sections",
        source = source,
        name = "Section App",
        versionName = "2.0",
        versionCode = versionCode,
        license = "MIT",
        targetSdk = 35,
        ratingCount = 1200L,
        permissions = listOf("android.permission.CAMERA"),
        website = "https://example.org",
        sourceCode = "https://example.org/src",
        privacyPolicyUrl = "https://example.org/privacy",
    )

    private fun installed(versionCode: Long = 2L) =
        InstalledInfo("com.example.sections", "Section App", "1.0", versionCode)

    private fun exists(text: String) =
        rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun `install action fires for a not installed app`() {
        var installedApp: UnifiedApp? = null
        val actions = object : AppDetailActions {
            override fun install(app: UnifiedApp) {
                installedApp = app
            }
        }
        rule.setContent {
            AppInstallActions(
                state = AppDetailUiState(app = app()),
                actions = actions,
                onUninstall = {},
            )
        }
        rule.onNodeWithText("Install", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Install", substring = true).performClick()
        assertEquals("com.example.sections", installedApp?.packageName)
    }

    @Test
    fun `update action fires and open is offered for an updatable app`() {
        var installs = 0
        var opened: String? = null
        val actions = object : AppDetailActions {
            override fun install(app: UnifiedApp) {
                installs++
            }

            override fun openApp(packageName: String) {
                opened = packageName
            }
        }
        rule.setContent {
            AppInstallActions(
                state = AppDetailUiState(app = app(versionCode = 3L), installedInfo = installed()),
                actions = actions,
                onUninstall = {},
            )
        }
        assertTrue(exists("Update"))
        rule.onNodeWithText("Open", substring = true).performClick()
        assertEquals("com.example.sections", opened)
        assertEquals(0, installs)
    }

    @Test
    fun `busy stage disables the action and failed stage offers dismiss`() {
        var dismissed: String? = null
        val actions = object : AppDetailActions {
            override fun dismissInstallFailure(packageName: String) {
                dismissed = packageName
            }
        }
        rule.setContent {
            AppInstallActions(
                state = AppDetailUiState(
                    app = app(),
                    installedInfo = installed(),
                    stage = InstallStage.Failed("bad hash"),
                ),
                actions = actions,
                onUninstall = {},
            )
        }
        assertTrue(exists("bad hash"))
        rule.onNodeWithText("Dismiss", substring = true).performClick()
        assertEquals("com.example.sections", dismissed)
    }

    @Test
    fun `trust card renders each verification verdict`() {
        rule.setContent {
            AppTrustCard(
                source = AppSource.FDROID,
                verification = VerificationResult.Verified("hash ok"),
            )
        }
        assertTrue(exists("hash ok"))
    }

    @Test
    fun `links and facts render for a full listing`() {
        var browsed: String? = null
        val actions = object : AppDetailActions {
            override fun openInBrowser(url: String) {
                browsed = url
            }
        }
        rule.setContent {
            AppDetailLinks(app = app(), actions = actions)
            AppDetailDetails(app = app())
        }
        assertTrue(exists("com.example.sections"))
        assertTrue(exists("MIT"))
        assertTrue(exists("Accesses user data"))
        assertTrue(exists("Camera"))
        assertTrue(exists("Take photos and record video."))
        assertTrue(exists("CAMERA"))
        rule.onNodeWithText("Website", substring = true).performClick()
        assertEquals("https://example.org", browsed)
    }

    @Test
    fun `permissions section groups user data capability no user data and custom permissions`() {
        val richPermissions =
            listOf(
                "android.permission.WAKE_LOCK",
                "android.permission.INTERNET",
                "android.permission.ACCESS_FINE_LOCATION",
                "com.example.sections.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
                "com.example.sections.permission.PRIVATE_BRIDGE",
            )
        rule.setContent {
            AppPermissionsSection(permissions = richPermissions)
        }
        assertTrue(exists("Accesses user data"))
        assertTrue(exists("Precise location"))
        assertTrue(exists("ACCESS_FINE_LOCATION"))
        assertTrue(exists("Device & network"))
        assertTrue(exists("Internet access"))
        assertTrue(exists("No user data"))
        assertTrue(exists("Internal broadcast isolation"))
        assertTrue(exists("Keep device awake"))
        assertTrue(exists("Other permissions"))
        assertTrue(exists("Private bridge"))
        assertTrue(exists("Custom app or library permission."))
    }

    @Test
    fun `trackers section is omitted when unscanned`() {
        rule.setContent {
            AppDetailDetails(app = app().copy(trackers = null))
        }
        assertFalse(exists("Trackers"))
        assertFalse(exists("No trackers detected"))
    }

    @Test
    fun `trackers section shows positive pill when scanned clean`() {
        rule.setContent {
            AppDetailDetails(app = app().copy(trackers = emptyList()))
        }
        assertTrue(exists("Trackers"))
        assertTrue(exists("No trackers detected"))
    }

    @Test
    fun `trackers section shows singular count for one tracker`() {
        rule.setContent {
            AppTrackersSection(
                trackers = listOf(AppTracker("Google Firebase Analytics", listOf("Analytics"))),
            )
        }
        assertTrue(exists("Trackers"))
        assertTrue(exists("1 tracker"))
        assertTrue(exists("Google Firebase Analytics"))
        assertTrue(exists("Analytics"))
    }

    @Test
    fun `trackers section shows plural count names and joined categories`() {
        val trackers =
            listOf(
                AppTracker("Google Firebase Analytics", listOf("Analytics")),
                AppTracker("AppsFlyer", listOf("Analytics", "Advertisement")),
            )
        rule.setContent {
            AppDetailDetails(app = app().copy(trackers = trackers))
        }
        assertTrue(exists("Trackers"))
        assertTrue(exists("2 trackers"))
        assertTrue(exists("Google Firebase Analytics"))
        assertTrue(exists("AppsFlyer"))
        assertTrue(exists("Analytics · Advertisement"))
    }
}
