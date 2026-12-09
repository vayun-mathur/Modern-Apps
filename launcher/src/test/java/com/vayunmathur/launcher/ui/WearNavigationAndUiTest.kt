package com.vayunmathur.launcher.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.ActivityInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.launcher.data.LauncherItemEntity
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.LauncherItemType
import com.vayunmathur.launcher.domain.WatchApp
import com.vayunmathur.launcher.domain.WearAppViewMode
import com.vayunmathur.launcher.domain.toRaw
import com.vayunmathur.launcher.platform.hotseatSyncSignature
import com.vayunmathur.library.util.NavBackStack
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WearNavigationAndUiTest {

    @get:Rule val rule = createComposeRule()

    @Test
    fun `pushWearRoute deduplicates consecutive duplicate routes`() {
        val stack = NavBackStack<WearRoute>(arrayOf(WearRoute.Home))
        pushWearRoute(stack, WearRoute.Drawer)
        pushWearRoute(stack, WearRoute.Drawer)
        assertEquals(listOf(WearRoute.Home, WearRoute.Drawer), stack.backStack)

        pushWearRoute(stack, WearRoute.AppView)
        pushWearRoute(stack, WearRoute.AppView)
        assertEquals(listOf(WearRoute.Home, WearRoute.Drawer, WearRoute.AppView), stack.backStack)
    }

    @Test
    fun `handleWearDismiss pops backStack above root and finishes only at root`() {
        val stack = NavBackStack<WearRoute>(arrayOf(WearRoute.Home, WearRoute.Drawer, WearRoute.AppView))
        var finishes = 0

        handleWearDismiss(stack) { finishes++ }
        assertEquals(listOf(WearRoute.Home, WearRoute.Drawer), stack.backStack)
        assertEquals(0, finishes)

        handleWearDismiss(stack) { finishes++ }
        assertEquals(listOf(WearRoute.Home), stack.backStack)
        assertEquals(0, finishes)

        handleWearDismiss(stack) { finishes++ }
        assertEquals(1, finishes)
    }

    @Test
    fun `manifest sets singleTask on WearMainActivity and queries watch face WallpaperService`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val info = ctx.packageManager.getActivityInfo(
            ComponentName(ctx, WearMainActivity::class.java),
            0,
        )
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)

        val manifestFile = findLauncherManifest()
        val manifestXml = manifestFile.readText()
        assertTrue(manifestXml.contains("android.service.wallpaper.WallpaperService"))
        assertTrue(manifestXml.contains("com.google.android.wearable.watchface.category.WATCH_FACE"))
    }

    @Test
    fun `WearAppViewScreen wires Open on phone button and mode toggles`() {
        var openOnPhoneCalls = 0
        var selectedMode: WearAppViewMode? = null
        var themed: Boolean? = null

        rule.setContent {
            MaterialTheme {
                WearAppViewScreen(
                    mode = WearAppViewMode.GRID,
                    themedIcons = false,
                    onModeChange = { selectedMode = it },
                    onThemedIconsChange = { themed = it },
                    onOpenOnPhone = { openOnPhoneCalls++ },
                )
            }
        }

        rule.onNodeWithText("List view").performScrollTo().performClick()
        assertEquals(WearAppViewMode.LIST, selectedMode)

        rule.onNodeWithText("Themed icons").performScrollTo().performClick()
        assertEquals(true, themed)

        rule.onNodeWithText("Open on phone").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, openOnPhoneCalls)
    }

    @Test
    fun `WearLauncherContent Apps header uses app view hint instead of Installing`() {
        rule.setContent {
            MaterialTheme {
                WearLauncherContent(
                    apps = listOf(WatchApp("com.example.notes", ".Main", "Notes")),
                    mode = WearAppViewMode.LIST,
                    installedEmpty = false,
                    onOpenFlashlight = {},
                    onLaunch = {},
                )
            }
        }
        rule.onNodeWithContentDescription("Long-press the Apps header for App view", substring = true)
            .assertIsDisplayed()
        assertFalse(
            runCatching {
                rule.onNodeWithContentDescription("Apps. Installing").assertExists()
                true
            }.getOrDefault(false),
        )
    }

    @Test
    fun `hotseatSyncSignature ignores desktop edits and detects hotseat mutations`() {
        val desktopItem = LauncherItemEntity(
            id = 1L,
            itemType = LauncherItemType.APPLICATION,
            containerId = ContainerRef.Desktop.toRaw(),
            packageName = "com.example.desk",
            className = ".Desk",
            title = "Desk",
            rank = 0,
        )
        val hotseatA = LauncherItemEntity(
            id = 2L,
            itemType = LauncherItemType.APPLICATION,
            containerId = ContainerRef.Hotseat.toRaw(),
            packageName = "com.example.a",
            className = ".A",
            title = "Alpha",
            rank = 0,
        )
        val hotseatB = LauncherItemEntity(
            id = 3L,
            itemType = LauncherItemType.APPLICATION,
            containerId = ContainerRef.Hotseat.toRaw(),
            packageName = "com.example.b",
            className = ".B",
            title = "Beta",
            rank = 1,
        )

        val base = hotseatSyncSignature(listOf(hotseatA))
        val desktopAdded = hotseatSyncSignature(listOf(hotseatA, desktopItem))
        val hotseatAdded = hotseatSyncSignature(listOf(hotseatA, hotseatB))
        val hotseatReordered = hotseatSyncSignature(listOf(hotseatA.copy(rank = 1), hotseatB.copy(rank = 0)))

        assertEquals(base, desktopAdded)
        assertNotEquals(base, hotseatAdded)
        assertNotEquals(hotseatAdded, hotseatReordered)
    }

    private fun findLauncherManifest(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (true) {
            val candidate = File(dir, "launcher/src/main/AndroidManifest.xml")
            if (candidate.isFile) return candidate
            val local = File(dir, "src/main/AndroidManifest.xml")
            if (local.isFile && dir.name == "launcher") return local
            dir = dir.parentFile ?: error("launcher/src/main/AndroidManifest.xml not found")
        }
    }
}
