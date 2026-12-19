package com.vayunmathur.appstore.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.vayunmathur.appstore.R
import com.vayunmathur.appstore.data.AppSource
import com.vayunmathur.appstore.data.UnifiedApp
import com.vayunmathur.appstore.data.WearRow
import com.vayunmathur.appstore.data.WearStore
import com.vayunmathur.appstore.platform.AppDetailActions
import com.vayunmathur.appstore.platform.AppDetailUiState
import com.vayunmathur.library.wearlink.appstore.PhoneWearState
import com.vayunmathur.library.wearlink.appstore.WatchAppEvent
import com.vayunmathur.library.wearlink.appstore.WatchAppPhase
import com.vayunmathur.library.wearlink.appstore.WearCatalog
import com.vayunmathur.library.wearlink.appstore.WearCatalogApp
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WearStoreScreenTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `wear store screen recomposes on catalog, phase, install request, and resumeTick updates`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = Files.createTempDirectory("wear-ui-recompose").toFile()
        try {
            var installedVersion = 0L
            val store = WearStore(dir, { installedVersion }, {})
            var resumeTick by mutableIntStateOf(0)

            rule.setContent {
                WearStoreScreen(store = store, resumeTick = resumeTick)
            }

            // Initially empty.
            rule.onNodeWithText(app.getString(R.string.wear_empty)).assertIsDisplayed()

            // Catalog push arrives -> recomposes to show the app row.
            val pkg = "com.example.notes"
            store.setCatalog(WearCatalog(listOf(WearCatalogApp(pkg, "Notes", "1.0", 2L))))
            rule.waitForIdle()
            rule.onNodeWithText("Notes").assertIsDisplayed()
            rule.onNodeWithText(app.getString(R.string.wear_state_listed)).assertIsDisplayed()

            // Verified APK arrives -> recomposes to READY_TO_INSTALL.
            store.apkFile(pkg).writeBytes("apk".toByteArray())
            store.recordVerifiedDownload(pkg, 2L)
            rule.waitForIdle()
            rule.onNodeWithText(app.getString(R.string.wear_state_ready)).assertIsDisplayed()

            // Phone requests install -> recomposes to distinct requested prompt string.
            store.noteInstallRequested(pkg)
            rule.waitForIdle()
            rule.onNodeWithText(app.getString(R.string.wear_state_ready_requested)).assertIsDisplayed()

            // Install finishes outside Compose -> bumping resumeTick recomposes to INSTALLED.
            installedVersion = 2L
            resumeTick++
            rule.waitForIdle()
            rule.onNodeWithText(app.getString(R.string.wear_state_installed)).assertIsDisplayed()
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `empty watch screen still renders Open on phone button`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        rule.setContent {
            WearStoreContent(rows = emptyList(), onInstall = {})
        }
        rule.onNodeWithText(app.getString(R.string.wear_empty)).assertIsDisplayed()
        rule.onNodeWithText("Open on phone").assertIsDisplayed()
    }

    @Test
    fun `installRequested uses distinct ready label string`() {
        val regular = wearPhaseLabelRes(WatchAppPhase.READY_TO_INSTALL, installRequested = false)
        val requested = wearPhaseLabelRes(WatchAppPhase.READY_TO_INSTALL, installRequested = true)
        assertEquals(R.string.wear_state_ready, regular)
        assertEquals(R.string.wear_state_ready_requested, requested)
        assertNotEquals(regular, requested)

        // Render both states in WearStoreContent to verify the chip displays the requested string.
        val app = ApplicationProvider.getApplicationContext<Application>()
        rule.setContent {
            WearStoreContent(
                rows = listOf(
                    WearRow(
                        app = WearCatalogApp("com.example.req", "Requested App", "1.0", 1L),
                        phase = WatchAppPhase.READY_TO_INSTALL,
                        installRequested = true,
                    ),
                ),
                onInstall = {},
            )
        }
        rule.onNodeWithText(app.getString(R.string.wear_state_ready_requested)).assertIsDisplayed()
    }

    @Test
    fun `phone detail hides watch install controls when app has no watch variant`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val phoneOnly = UnifiedApp(
            packageName = "com.vayunmathur.calculator",
            source = AppSource.MODERN_APPS,
            name = "Calculator",
            apkUrl = "https://static.maproj.org/fdroid/repo/calculator.apk",
        )
        rule.setContent {
            AppWearSection(
                state = AppDetailUiState(
                    app = phoneOnly,
                    watchConnected = true,
                    hasWatchVariant = false,
                    wearState = PhoneWearState.NOT_DOWNLOADED,
                ),
                actions = AppDetailActions.Noop,
            )
        }
        rule.onNodeWithText(app.getString(R.string.wear_title)).assertDoesNotExist()
        rule.onNodeWithText(app.getString(R.string.wear_send)).assertDoesNotExist()
    }
}
