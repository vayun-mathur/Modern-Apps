package com.vayunmathur.launcher.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material.MaterialTheme as WearMaterialTheme
import com.vayunmathur.launcher.Route
import com.vayunmathur.launcher.data.WearLauncherStore
import com.vayunmathur.library.ui.DynamicTheme
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class LauncherLoadingScreenTest {

    @get:Rule val rule = createComposeRule()

    @Test
    fun `loading routes serialize cleanly`() {
        val phoneEncoded = Json.encodeToString<Route>(Route.Loading)
        assertEquals(Route.Loading, Json.decodeFromString<Route>(phoneEncoded))

        val tvEncoded = Json.encodeToString<TvRoute>(TvRoute.Loading)
        assertEquals(TvRoute.Loading, Json.decodeFromString<TvRoute>(tvEncoded))

        val wearEncoded = Json.encodeToString<WearRoute>(WearRoute.Loading)
        assertEquals(WearRoute.Loading, Json.decodeFromString<WearRoute>(wearEncoded))
    }

    @Test
    fun `LauncherLoadingScreen composes cleanly with no empty-state text`() {
        rule.setContent {
            DynamicTheme(darkTheme = true) {
                LauncherLoadingScreen()
            }
        }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("No apps found").fetchSemanticsNodes().size)
    }

    @Test
    fun `TvLauncherLoadingScreen keeps header and disabled utility tiles without Loading apps text`() {
        rule.setContent {
            DynamicTheme(darkTheme = true) {
                TvLauncherLoadingScreen()
            }
        }
        rule.onNodeWithText("Add app").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithText("Reorder").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithText("Settings").assertIsDisplayed().assertIsNotEnabled()
        assertEquals(0, rule.onAllNodesWithText("Loading apps…").fetchSemanticsNodes().size)
    }

    @Test
    fun `WearLauncherLoadingScreen composes cleanly and drawer suppresses No apps while loading`() {
        rule.setContent {
            WearMaterialTheme {
                WearLauncherLoadingScreen()
            }
        }
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("No apps").fetchSemanticsNodes().size)
    }

    @Test
    fun `WearLauncherContent omits No apps empty state while hasLoaded is false`() {
        rule.setContent {
            WearMaterialTheme {
                WearLauncherContent(
                    apps = emptyList(),
                    installedEmpty = true,
                    hasLoaded = false,
                    onOpenFlashlight = {},
                    onLaunch = {},
                )
            }
        }
        rule.onNodeWithText("Apps").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("No apps").fetchSemanticsNodes().size)
    }

    @Test
    fun `WearLauncherStore hasLoaded flips true after empty disk hydration`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val tempDir: File = Files.createTempDirectory("wear-store-loading-test").toFile()
        try {
            val store = WearLauncherStore(
                context = app,
                filesDir = tempDir,
                publishState = { _, _ -> },
                installedCountLoader = { 0 },
            )
            store.awaitLoaded()
            assertTrue(store.hasLoaded.value)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
