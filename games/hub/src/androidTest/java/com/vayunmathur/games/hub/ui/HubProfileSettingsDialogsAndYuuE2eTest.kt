package com.vayunmathur.games.hub.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.vayunmathur.games.hub.data.YUU_STARTER_PRESETS
import com.vayunmathur.games.hub.data.YuuShareCode
import com.vayunmathur.games.hub.data.entities.AchievementDefEntity
import com.vayunmathur.games.hub.data.entities.AchievementProgressEntity
import com.vayunmathur.games.hub.data.entities.HubGameEntity
import com.vayunmathur.games.hub.data.entities.PlaySessionEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Profile settings/customization, Edit profile dialog Cancel & Confirm (Save) + persistence
 * across relaunch + blank-name guard, empty vs seeded stats & level table, and dev-build
 * Yuu plaza/editor lifecycle E2E tests.
 */
@RunWith(AndroidJUnit4::class)
class HubProfileSettingsDialogsAndYuuE2eTest {
    @Before
    fun setUp() =
        runBlocking {
            HubE2eHarness.clearAllHubData()
        }

    @After
    fun tearDown() =
        runBlocking {
            HubE2eHarness.clearAllHubData()
        }

    @Test
    fun profile_emptyVsSeeded_showsAccurateStatsXpAndLevelTableMarker() =
        runBlocking {
            // 1. Empty state on a clean profile.
            val device = HubE2eHarness.launchHub()
            HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_PROFILE)

            HubE2eHarness.waitText(device, "Player", HubE2eHarness.NAV_TIMEOUT_MS)
            HubE2eHarness.waitText(device, "Level 1 • Beginner")
            HubE2eHarness.waitText(device, "0 XP total")
            HubE2eHarness.scrollUntilVisible(device, "Stats")
            HubE2eHarness.waitText(device, "0m")
            HubE2eHarness.waitText(device, "0/0")
            HubE2eHarness.waitText(device, "0d")
            HubE2eHarness.scrollUntilVisible(device, "Level table")
            HubE2eHarness.scrollUntilVisible(device, "Level 1 — Beginner (you)")

            // 2. Seed deterministic games, 950 XP (Level 4 Casual Gamer), and 3-day streak.
            seedProfileStatsFixture()
            val relaunched = HubE2eHarness.launchHub()
            HubE2eHarness.clickBottomMost(relaunched, HubE2eHarness.TAB_PROFILE)

            HubE2eHarness.waitText(relaunched, "Level 4 • Casual Gamer", HubE2eHarness.NAV_TIMEOUT_MS)
            HubE2eHarness.waitText(relaunched, "950 XP total")
            HubE2eHarness.waitText(relaunched, "650 XP to L5")
            HubE2eHarness.waitText(relaunched, "Next: 1600 XP")

            HubE2eHarness.scrollUntilVisible(relaunched, "Stats")
            HubE2eHarness.waitText(relaunched, "1h 30m")
            HubE2eHarness.waitText(relaunched, "4")
            HubE2eHarness.waitText(relaunched, "3/5")
            HubE2eHarness.waitText(relaunched, "2")
            HubE2eHarness.waitText(relaunched, "950")
            HubE2eHarness.waitText(relaunched, "3d")

            HubE2eHarness.scrollUntilVisible(relaunched, "Level table")
            HubE2eHarness.scrollUntilVisible(relaunched, "Level 4 — Casual Gamer (you)")
            assertEquals(HubE2eHarness.packageName, relaunched.currentPackageName)
        }

    @Test
    fun profileEditDialog_cancel_discardsNameAndAvatarEdits() {
        val device = HubE2eHarness.launchHub()
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_PROFILE)
        HubE2eHarness.waitText(device, "Player", HubE2eHarness.NAV_TIMEOUT_MS)

        // Open Edit profile dialog from top-bar Edit action.
        HubE2eHarness.clickDesc(device, "Edit")
        HubE2eHarness.waitText(device, "Edit profile")
        HubE2eHarness.waitText(device, "Display name")
        HubE2eHarness.waitText(device, "Avatar")

        // Mutate both name and avatar choice, then tap Cancel.
        HubE2eHarness.setEditText(device, 0, "Unsaved Pilot")
        HubE2eHarness.scrollRowUntilVisible(device, anchorText = "Person", targetText = "Trophy")
        HubE2eHarness.clickText(device, "Trophy")
        assertTrue(
            "Trophy avatar chip did not select inside Edit profile dialog",
            HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                HubE2eHarness.isChipSelected(device, "Trophy")
            },
        )

        HubE2eHarness.clickDialogButton(device, "Edit profile", "Cancel")
        assertTrue(
            "Edit profile dialog did not close on Cancel",
            HubE2eHarness.waitGone(device, "Edit profile"),
        )

        // Original profile remains untouched.
        HubE2eHarness.waitText(device, "Player")
        assertNull(
            "cancelled display name leaked onto ProfileScreen",
            device.findObject(By.text("Unsaved Pilot")),
        )

        // Re-opening the dialog proves local edits were discarded rather than retained.
        HubE2eHarness.clickDesc(device, "Edit")
        HubE2eHarness.waitText(device, "Edit profile")
        assertNull(
            "cancelled display name reappeared when Edit profile reopened",
            device.findObject(By.text("Unsaved Pilot")),
        )
        HubE2eHarness.clickDialogButton(device, "Edit profile", "Cancel")
        assertTrue(HubE2eHarness.waitGone(device, "Edit profile"))
        assertEquals(HubE2eHarness.packageName, device.currentPackageName)
    }

    @Test
    fun profileEditDialog_confirmSave_persistsAcrossRelaunchAndGuardsBlankName() {
        val device = HubE2eHarness.launchHub()
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_PROFILE)
        HubE2eHarness.waitText(device, "Player", HubE2eHarness.NAV_TIMEOUT_MS)

        // Edit display name + select Controller avatar + Confirm Save.
        HubE2eHarness.clickDesc(device, "Edit")
        HubE2eHarness.waitText(device, "Edit profile")
        HubE2eHarness.setEditText(device, 0, "Arcade Ace")
        HubE2eHarness.clickText(device, "Controller")
        assertTrue(
            "Controller avatar chip did not select",
            HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                HubE2eHarness.isChipSelected(device, "Controller")
            },
        )

        HubE2eHarness.clickDialogButton(device, "Edit profile", "Save")
        assertTrue(
            "Edit profile dialog did not close on Save",
            HubE2eHarness.waitGone(device, "Edit profile"),
        )
        HubE2eHarness.waitText(device, "Arcade Ace")

        // Home dashboard reflects the updated player name immediately.
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_HOME)
        HubE2eHarness.waitText(device, "Arcade Ace", HubE2eHarness.NAV_TIMEOUT_MS)

        // Force full activity relaunch and verify both name and avatar persisted in Room.
        val relaunched = HubE2eHarness.launchHub()
        HubE2eHarness.waitText(relaunched, "Arcade Ace", HubE2eHarness.NAV_TIMEOUT_MS)
        HubE2eHarness.clickBottomMost(relaunched, HubE2eHarness.TAB_PROFILE)
        HubE2eHarness.waitText(relaunched, "Arcade Ace", HubE2eHarness.NAV_TIMEOUT_MS)

        HubE2eHarness.clickDesc(relaunched, "Edit")
        HubE2eHarness.waitText(relaunched, "Edit profile")
        assertTrue(
            "saved Controller avatar chip was not restored after relaunch",
            HubE2eHarness.pollUntil(HubE2eHarness.EFFECT_TIMEOUT_MS) {
                HubE2eHarness.isChipSelected(relaunched, "Controller")
            },
        )

        // Blank-name guard: saving whitespace keeps the existing display name.
        HubE2eHarness.setEditText(relaunched, 0, "   ")
        HubE2eHarness.clickDialogButton(relaunched, "Edit profile", "Save")
        assertTrue(HubE2eHarness.waitGone(relaunched, "Edit profile"))
        HubE2eHarness.waitText(relaunched, "Arcade Ace")
        assertEquals(HubE2eHarness.packageName, relaunched.currentPackageName)
    }

    @Test
    fun yuuPlazaAndStudio_createPresetPoseShareImportProfileLinkAndConfirmedDelete() {
        val device = HubE2eHarness.launchHub()
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_YUU)

        // Empty state.
        HubE2eHarness.waitText(device, "No Yuus yet", HubE2eHarness.NAV_TIMEOUT_MS)
        HubE2eHarness.waitText(device, "Tap + to create a Yuu")

        // Open Yuu Studio via FAB.
        HubE2eHarness.clickDesc(device, "Add")
        HubE2eHarness.waitText(device, "Pose", HubE2eHarness.NAV_TIMEOUT_MS)
        HubE2eHarness.waitText(device, "Starter presets")
        HubE2eHarness.waitText(device, "Face")
        HubE2eHarness.waitText(device, "Hair")

        // Saving with a blank name shows the inline validation error and stays in Studio.
        HubE2eHarness.clickDesc(device, "Save")
        HubE2eHarness.waitText(device, "Give your Yuu a name", HubE2eHarness.EFFECT_TIMEOUT_MS)

        // Pick a starter preset, pose, and switch across Studio categories.
        HubE2eHarness.clickText(device, "Explorer")
        HubE2eHarness.clickText(device, "Cheer")
        HubE2eHarness.scrollRowUntilVisible(device, anchorText = "Face", targetText = "Outfit")
        HubE2eHarness.clickTopMost(device, "Outfit")
        HubE2eHarness.waitText(device, "Outfit style")
        HubE2eHarness.clickTopMost(device, "Hair")
        HubE2eHarness.waitText(device, "Hairstyle")
        HubE2eHarness.clickTopMost(device, "Face")
        HubE2eHarness.waitText(device, "Face shape")

        // Save valid name -> returns to Yuu Plaza with the created card.
        HubE2eHarness.setEditText(device, 0, "Pixel Hero")
        HubE2eHarness.clickDesc(device, "Save")
        HubE2eHarness.waitText(device, "Pixel Hero", HubE2eHarness.NAV_TIMEOUT_MS)

        // Set as profile avatar -> badge appears & Profile tab displays the Yuu pose gallery.
        HubE2eHarness.clickDesc(device, "More")
        HubE2eHarness.clickText(device, "Set as profile avatar")
        HubE2eHarness.waitText(device, "Profile avatar", HubE2eHarness.EFFECT_TIMEOUT_MS)

        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_PROFILE)
        HubE2eHarness.waitText(device, "Cheer", HubE2eHarness.NAV_TIMEOUT_MS)
        HubE2eHarness.clickBottomMost(device, HubE2eHarness.TAB_YUU)

        // Offline Share Code export dialog displays YUU1: code.
        HubE2eHarness.clickDesc(device, "More")
        HubE2eHarness.clickText(device, "Share code")
        HubE2eHarness.waitText(device, "Share Yuu code", HubE2eHarness.EFFECT_TIMEOUT_MS)
        HubE2eHarness.waitTextContains(device, YuuShareCode.PREFIX)
        HubE2eHarness.clickDialogButton(device, "Share Yuu code", "Cancel")
        assertTrue(HubE2eHarness.waitGone(device, "Share Yuu code"))

        // Offline Share Code import dialog rejects bad input and imports valid code.
        HubE2eHarness.clickDesc(device, "Paste")
        HubE2eHarness.waitText(device, "Import Yuu code", HubE2eHarness.EFFECT_TIMEOUT_MS)
        HubE2eHarness.setEditText(device, 0, "invalid-code")
        HubE2eHarness.waitTextContains(device, "isn't valid")
        val validCode = YuuShareCode.encode("Imported Racer", YUU_STARTER_PRESETS[1].config)
        HubE2eHarness.setEditText(device, 0, validCode)
        HubE2eHarness.waitText(device, "Ready to import")
        HubE2eHarness.clickDialogButton(device, "Import Yuu code", "Import")
        HubE2eHarness.waitText(device, "Imported Racer", HubE2eHarness.NAV_TIMEOUT_MS)

        // Edit & rename, then duplicate.
        HubE2eHarness.clickDesc(device, "More")
        HubE2eHarness.clickText(device, "Edit")
        HubE2eHarness.waitText(device, "Pose", HubE2eHarness.NAV_TIMEOUT_MS)
        HubE2eHarness.setEditText(device, 0, "Pixel Champion")
        HubE2eHarness.clickDesc(device, "Save")
        HubE2eHarness.waitText(device, "Pixel Champion", HubE2eHarness.NAV_TIMEOUT_MS)

        HubE2eHarness.clickDesc(device, "More")
        HubE2eHarness.clickText(device, "Duplicate")
        HubE2eHarness.waitText(device, "Pixel Champion copy", HubE2eHarness.EFFECT_TIMEOUT_MS)

        // Delete confirmation dialog Cancel keeps the Yuu, Delete removes all 3 cards -> empty state.
        HubE2eHarness.clickDesc(device, "More")
        HubE2eHarness.clickText(device, "Delete")
        HubE2eHarness.waitText(device, "Delete Yuu?", HubE2eHarness.EFFECT_TIMEOUT_MS)
        HubE2eHarness.clickDialogButton(device, "Delete Yuu?", "Cancel")
        assertTrue(HubE2eHarness.waitGone(device, "Delete Yuu?"))

        repeat(3) {
            HubE2eHarness.clickDesc(device, "More")
            HubE2eHarness.clickText(device, "Delete")
            HubE2eHarness.waitText(device, "Delete Yuu?", HubE2eHarness.EFFECT_TIMEOUT_MS)
            HubE2eHarness.clickDialogButton(device, "Delete Yuu?", "Delete")
            assertTrue(HubE2eHarness.waitGone(device, "Delete Yuu?"))
        }
        HubE2eHarness.waitText(device, "No Yuus yet", HubE2eHarness.EFFECT_TIMEOUT_MS)
        assertEquals(HubE2eHarness.packageName, device.currentPackageName)
    }

    private suspend fun seedProfileStatsFixture() {
        val repo = HubE2eHarness.repository
        val day0 = HubE2eHarness.sessionDayStartMs(daysAgo = 0)
        val day1 = HubE2eHarness.sessionDayStartMs(daysAgo = 1)
        val day2 = HubE2eHarness.sessionDayStartMs(daysAgo = 2)

        repo.games.upsertGame(
            HubGameEntity(
                gameId = "kart",
                packageName = "com.vayunmathur.games.kart",
                displayName = "Kart",
                registeredAt = day2,
                lastSeenAt = day0,
                lastPlayedAt = day0,
                totalPlaytimeMs = 3_600_000L,
                totalSessions = 3,
            ),
        )
        repo.games.upsertGame(
            HubGameEntity(
                gameId = "chess",
                packageName = "com.vayunmathur.games.chess",
                displayName = "Chess",
                registeredAt = day2,
                lastSeenAt = day1,
                lastPlayedAt = day1,
                totalPlaytimeMs = 1_800_000L,
                totalSessions = 1,
            ),
        )

        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "kart",
                sessionId = "e2e-prof-s0",
                startTime = day0,
                endTime = day0 + 1_200_000L,
                durationMs = 1_200_000L,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "kart",
                sessionId = "e2e-prof-s1",
                startTime = day1,
                endTime = day1 + 1_200_000L,
                durationMs = 1_200_000L,
            ),
        )
        repo.sessions.upsertSession(
            PlaySessionEntity(
                gameId = "chess",
                sessionId = "e2e-prof-s2",
                startTime = day2,
                endTime = day2 + 1_200_000L,
                durationMs = 1_200_000L,
            ),
        )

        // 5 defs, 3 unlocked => 400 + 350 + 200 = 950 XP => Level 4 (Casual Gamer).
        seedAchievement("kart", "p1", "P1", xp = 400, unlocked = true)
        seedAchievement("kart", "p2", "P2", xp = 350, unlocked = true)
        seedAchievement("chess", "p3", "P3", xp = 200, unlocked = true)
        seedAchievement("chess", "p4", "P4", xp = 100, unlocked = false)
        seedAchievement("chess", "p5", "P5", xp = 100, unlocked = false)
    }

    private suspend fun seedAchievement(
        gameId: String,
        achId: String,
        name: String,
        xp: Int,
        unlocked: Boolean,
    ) {
        val repo = HubE2eHarness.repository
        repo.achievements.upsertDef(
            AchievementDefEntity(
                gameId = gameId,
                achievementId = achId,
                name = name,
                description = "Profile stats fixture $name",
                xpReward = xp,
            ),
        )
        repo.achievements.upsertProgress(
            AchievementProgressEntity(
                gameId = gameId,
                achievementId = achId,
                progress = if (unlocked) 1 else 0,
                isUnlocked = unlocked,
                unlockedAt = if (unlocked) HubE2eHarness.FIXED_PAST_TS else null,
                lastUpdated = HubE2eHarness.FIXED_PAST_TS,
            ),
        )
    }
}
