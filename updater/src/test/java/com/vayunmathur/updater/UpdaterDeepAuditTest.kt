package com.vayunmathur.updater

import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.updater.domain.OtaArtifacts
import com.vayunmathur.updater.domain.OtaPackageMetadata
import com.vayunmathur.updater.domain.OtaPackageValidation
import com.vayunmathur.updater.domain.PayloadProperties
import com.vayunmathur.updater.domain.UpdateMetadata
import com.vayunmathur.updater.platform.FakeHttpsConnection
import com.vayunmathur.updater.platform.OtaDownloader
import com.vayunmathur.updater.platform.OtaInstaller
import com.vayunmathur.updater.platform.TestSysProps
import com.vayunmathur.updater.platform.UpdateChecker
import com.vayunmathur.updater.platform.UpdaterUiState
import com.vayunmathur.updater.platform.UpdaterViewModel
import com.vayunmathur.updater.service.UpdateInstallService
import com.vayunmathur.updater.ui.UpdaterLoadingScreen
import com.vayunmathur.updater.ui.UpdaterScreen
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.net.URL
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class UpdaterDeepAuditTest {
    @get:Rule
    val rule = createComposeRule()

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    @AfterTest
    fun tearDown() {
        UpdateChecker.connectionOverride = null
        OtaDownloader.connectionOverride = null
        OtaDownloader.updateFileOverride = null
        TestSysProps.reset()
    }

    @Test
    fun `path segment validation rejects traversal and injection characters`() {
        assertTrue(OtaArtifacts.isSafePathSegment("shiba"))
        assertTrue(OtaArtifacts.isSafePathSegment("2026090700"))
        assertTrue(OtaArtifacts.isSafePathSegment("shiba-incremental-2026090500-2026090700.zip"))
        assertFalse(OtaArtifacts.isSafePathSegment(""))
        assertFalse(OtaArtifacts.isSafePathSegment(".."))
        assertFalse(OtaArtifacts.isSafePathSegment("../evil"))
        assertFalse(OtaArtifacts.isSafePathSegment("shiba/../../x"))
        assertFalse(OtaArtifacts.isSafePathSegment("shiba\\x"))
        assertFalse(OtaArtifacts.isSafePathSegment("shiba?token=1"))
        assertFalse(OtaArtifacts.isSafePathSegment("shiba#frag"))
        assertFalse(OtaArtifacts.isSafePathSegment("shiba extra"))
    }

    @Test
    fun `payload properties reject empty values and non-positive numeric sizes`() {
        val emptyHash =
            PayloadProperties.parse(
                sequenceOf("FILE_HASH=", "FILE_SIZE=10", "METADATA_HASH=b", "METADATA_SIZE=20"),
            )
        assertIs<PayloadProperties.Result.Rejected>(emptyHash)

        val zeroSize =
            PayloadProperties.parse(
                sequenceOf("FILE_HASH=a", "FILE_SIZE=0", "METADATA_HASH=b", "METADATA_SIZE=20"),
            )
        assertIs<PayloadProperties.Result.Rejected>(zeroSize)

        val badSize =
            PayloadProperties.parse(
                sequenceOf("FILE_HASH=a", "FILE_SIZE=10", "METADATA_HASH=b", "METADATA_SIZE=abc"),
            )
        assertIs<PayloadProperties.Result.Rejected>(badSize)
    }

    @Test
    fun `ota package validation fails closed on invalid expected inputs and blank incremental source`() {
        val metadata =
            OtaPackageMetadata(
                postTimestamp = 100L,
                postBuildIncremental = "2026090700",
                preDevice = "shiba",
                serialNo = null,
                otaType = "AB",
                preBuildIncremental = "",
                preBuildFingerprint = "",
                streamingPropertyFiles = listOf("payload.bin:1234:5678"),
            )
        val blankExpectedDevice =
            OtaPackageValidation.Expected(
                buildDateUtcSeconds = 100L,
                targetBuild = "2026090700",
                device = "",
                currentBuild = "2026090500",
                currentFingerprint = "fp",
            )
        assertIs<OtaPackageValidation.Result.Rejected>(
            OtaPackageValidation.validate(metadata.copy(preDevice = ""), blankExpectedDevice),
        )

        val blankCurrentIncremental =
            OtaPackageValidation.Expected(
                buildDateUtcSeconds = 100L,
                targetBuild = "2026090700",
                device = "shiba",
                currentBuild = "",
                currentFingerprint = "",
            )
        assertIs<OtaPackageValidation.Result.Rejected>(
            OtaPackageValidation.validate(metadata, blankCurrentIncremental),
        )
    }

    @Test
    fun `update checker rejects unsafe device names and oversized metadata lines`() {
        TestSysProps.setRunningBuild(dateUtcSeconds = 1000L, device = "../shiba")
        val badDevice = assertIs<UpdateChecker.Result.Failed>(UpdateChecker.check())
        assertTrue(badDevice.reason.contains("device"))

        TestSysProps.setRunningBuild(dateUtcSeconds = 1000L, device = "shiba")
        val oversized = "2".repeat(5000)
        UpdateChecker.connectionOverride = { url ->
            FakeHttpsConnection(URL(url), 200, oversized.toByteArray())
        }
        val tooLarge = assertIs<UpdateChecker.Result.Failed>(UpdateChecker.check())
        assertTrue(tooLarge.reason.contains("could not reach"))
    }

    @Test
    fun `ota downloader refuses non-HTTPS server and unsafe artifact segments cleanly`() =
        runBlocking {
            val staged = File(app.cacheDir, "audit-ota-https.zip")
            OtaDownloader.updateFileOverride = staged
            try {
                TestSysProps.set("ro.maos.ota.server", "http://127.0.0.1:9")
                OtaDownloader.connectionOverride = null
                val httpResult = OtaDownloader.download(app, "shiba", "2026090500", "2026090700") { _, _ -> }
                assertIs<OtaDownloader.Result.Failed>(httpResult)

                TestSysProps.set("ro.maos.ota.server", "https://ota.example")
                val traversalResult =
                    OtaDownloader.download(app, "../shiba", "2026090500", "2026090700") { _, _ -> }
                assertIs<OtaDownloader.Result.Failed>(traversalResult)
            } finally {
                staged.delete()
            }
            Unit
        }

    @Test
    fun `ota installer rejects missing or directory package files`() =
        runBlocking {
            val expected =
                OtaPackageValidation.Expected(
                    buildDateUtcSeconds = 100L,
                    targetBuild = "2026090700",
                    device = "shiba",
                    currentBuild = "2026090500",
                    currentFingerprint = "fp",
                )
            val missing = File(app.cacheDir, "does-not-exist-audit.zip")
            assertIs<OtaInstaller.Result.Failed>(OtaInstaller.install(missing, expected, {}, {}))
            assertIs<OtaInstaller.Result.Failed>(OtaInstaller.install(app.cacheDir, expected, {}, {}))
            Unit
        }

    @Test
    fun `install service rejects traversal target build immediately`() {
        val intent =
            Intent(app, UpdateInstallService::class.java)
                .putExtra("build", "../2026090700")
                .putExtra("build_date", 100L)
        val service = Robolectric.buildService(UpdateInstallService::class.java, intent).create().get()
        service.onStartCommand(intent, 0, 1)
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun `view model preserves check failure across process death via saved state handle`() {
        TestSysProps.setRunningBuild(dateUtcSeconds = 1000L)
        val savedState = SavedStateHandle()
        UpdateChecker.connectionOverride = { url ->
            FakeHttpsConnection(URL(url), 200, "<html>portal</html>".toByteArray())
        }
        val first = UpdaterViewModel(app, savedState)
        awaitCondition { first.hasLoaded.value }
        first.checkNow()
        awaitCondition { !first.state.checking && first.state.lastFailure != null }
        val recordedFailure = first.state.lastFailure

        val recreated = UpdaterViewModel(app, savedState)
        awaitCondition { recreated.hasLoaded.value }
        assertEquals(recordedFailure, recreated.state.lastFailure)

        UpdateChecker.connectionOverride = { url ->
            FakeHttpsConnection(URL(url), 200, "2026090500 1000 shiba stable".toByteArray())
        }
        recreated.checkNow()
        awaitCondition { !recreated.state.checking && recreated.state.lastCheckedMillis > 0L }
        assertNull(recreated.state.lastFailure)
        assertNull(savedState["last_failure"])
    }

    @Test
    fun `updater screen exposes headings live regions and 48dp check button`() {
        rule.setContent {
            DynamicTheme {
                UpdaterScreen(
                    state =
                        UpdaterUiState(
                            currentBuild = "2026090500",
                            lastFailure = "could not reach https://ota.example/shiba-stable",
                        ),
                    onCheckNow = {},
                    onAutoInstallChanged = {},
                    onMeteredAllowedChanged = {},
                )
            }
        }
        val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val isPoliteLiveRegion =
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

        rule
            .onNodeWithText("Could not check for updates")
            .assert(isHeading)
            .assert(isPoliteLiveRegion)
        rule
            .onNodeWithText("could not reach https://ota.example/shiba-stable")
            .assert(isPoliteLiveRegion)
        rule.onNodeWithText("Update preferences").assert(isHeading)
        rule.onNodeWithText("Check now").assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `loading screen announces loading state for talkback`() {
        rule.setContent {
            DynamicTheme {
                UpdaterLoadingScreen()
            }
        }
        rule
            .onNodeWithContentDescription("Loading update status…")
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
            )
    }

    @Config(qualifiers = "w1100dp-h700dp-land")
    @Test
    fun `expanded wide layout renders status card and preferences side by side`() {
        var checked = false
        rule.setContent {
            DynamicTheme {
                UpdaterScreen(
                    state =
                        UpdaterUiState(
                            currentBuild = "2026090500",
                            available = UpdateMetadata("2026090700", 2000L),
                            lastCheckedMillis = 1234L,
                        ),
                    onCheckNow = { checked = true },
                    onAutoInstallChanged = {},
                    onMeteredAllowedChanged = {},
                )
            }
        }
        rule.onNodeWithText("Update available: 2026090700").assertIsDisplayed()
        rule.onNodeWithText("Update preferences").assertIsDisplayed()
        rule.onNodeWithText("Install updates automatically").assertIsDisplayed()
        rule.onNodeWithText("Use mobile data").assertIsDisplayed()
        rule.onNodeWithText("Check now").performClick()
        assertTrue(checked)
    }

    private fun awaitCondition(condition: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }
}
