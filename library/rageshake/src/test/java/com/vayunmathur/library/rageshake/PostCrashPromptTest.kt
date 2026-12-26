package com.vayunmathur.library.rageshake

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.io.path.createTempDirectory

class PostCrashPromptTest {
    @Test
    fun realCrashAfterLastUpdatePromptsOnceThenUpdatesWatermark() {
        val dir = createTempDirectory("postcrash-real").toFile()
        try {
            assertTrue(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = T_CRASH + 50L,
                    latestExitWasCrashOrAnr = true,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = T_CRASH + 50L,
                    latestExitWasCrashOrAnr = true,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
            assertTrue(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_NEWER_CRASH,
                    latestExitMillis = T_NEWER_CRASH,
                    latestExitWasCrashOrAnr = true,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_NEWER_CRASH,
                    latestExitMillis = T_NEWER_CRASH,
                    latestExitWasCrashOrAnr = true,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun realAnrOrNativeCrashWithoutJvmCrashFilePromptsOnce() {
        val dir = createTempDirectory("postcrash-anr").toFile()
        try {
            assertTrue(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = 0L,
                    latestExitMillis = T_CRASH,
                    latestExitWasCrashOrAnr = true,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = 0L,
                    latestExitMillis = T_CRASH,
                    latestExitWasCrashOrAnr = true,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun jvmCrashWithoutExitHistoryPromptsOnce() {
        val dir = createTempDirectory("postcrash-jvm-only").toFile()
        try {
            assertTrue(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = 0L,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = 0L,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun oldCrashBeforeLastUpdateIsSuppressedAndAdvancesWatermark() {
        val dir = createTempDirectory("postcrash-before-update").toFile()
        try {
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = T_CRASH,
                    latestExitWasCrashOrAnr = true,
                    lastUpdateTimeMillis = T_UPDATE_NEW,
                ),
            )
            // Watermark was silently advanced, so the old crash cannot resurface even without lastUpdateTime.
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = T_CRASH,
                    latestExitWasCrashOrAnr = true,
                    lastUpdateTimeMillis = 0L,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun oldJvmOnlyCrashBeforeLastUpdateIsSuppressedAndAdvancesWatermark() {
        val dir = createTempDirectory("postcrash-jvm-before-update").toFile()
        try {
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = 0L,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = T_UPDATE_NEW,
                ),
            )
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = 0L,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = 0L,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun priorCrashFollowedByNonCrashExitIsSuppressedAndAdvancesWatermark() {
        val dir = createTempDirectory("postcrash-noncrash-exit").toFile()
        try {
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = T_NON_CRASH_EXIT,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
            // Watermark advanced to T_NON_CRASH_EXIT, so stale jvmCrashMillis won't trigger later either.
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_CRASH,
                    latestExitMillis = 0L,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
            // A crash strictly newer than the non-crash exit still triggers normally.
            assertTrue(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_NEWER_CRASH,
                    latestExitMillis = T_NEWER_CRASH,
                    latestExitWasCrashOrAnr = true,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun nonCrashExitFollowedByNewerJvmCrashAfterLastUpdatePromptsOnce() {
        val dir = createTempDirectory("postcrash-newer-jvm").toFile()
        try {
            assertTrue(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_NEWER_CRASH,
                    latestExitMillis = T_NON_CRASH_EXIT,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_NEWER_CRASH,
                    latestExitMillis = T_NON_CRASH_EXIT,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun nonCrashExitFollowedByNewerJvmCrashBeforeLastUpdateIsSuppressed() {
        val dir = createTempDirectory("postcrash-newer-jvm-pre-update").toFile()
        try {
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_NEWER_CRASH,
                    latestExitMillis = T_NON_CRASH_EXIT,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = T_UPDATE_NEW,
                ),
            )
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = T_NEWER_CRASH,
                    latestExitMillis = 0L,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = 0L,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun noCrashAndNoExitNeverPrompts() {
        val dir = createTempDirectory("postcrash-empty").toFile()
        try {
            assertFalse(
                PostCrashPrompt.shouldPromptForCrash(
                    filesDir = dir,
                    jvmCrashMillis = 0L,
                    latestExitMillis = 0L,
                    latestExitWasCrashOrAnr = false,
                    lastUpdateTimeMillis = T_UPDATE_OLD,
                ),
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    private companion object {
        const val T_UPDATE_OLD = 1_700_000_000_000L
        const val T_CRASH = 1_700_000_010_000L
        const val T_NON_CRASH_EXIT = 1_700_000_020_000L
        const val T_NEWER_CRASH = 1_700_000_030_000L
        const val T_UPDATE_NEW = 1_700_000_050_000L
    }
}
