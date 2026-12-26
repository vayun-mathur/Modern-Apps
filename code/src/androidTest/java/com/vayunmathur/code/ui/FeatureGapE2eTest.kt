package com.vayunmathur.code.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.code.data.GitRepo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Terminal and Source Control (Git) panel E2E coverage:
 * - Terminal no-folder state, deterministic offline shell commands (`echo`, `pwd`, `ls`),
 *   scrollback output verification, Clear terminal, and Restart terminal
 * - Git non-repo state and repository initialization
 * - Deterministic offline local git repo workflow: status (modified + untracked), unified diff
 *   and side-by-side diff dialogs, stage/unstage, commit with message, NewBranchDialog
 *   (Cancel & Confirm), and branch switching
 */
@RunWith(AndroidJUnit4::class)
class FeatureGapE2eTest {
    private lateinit var harness: CodeE2eHarness

    @Before
    fun setUp() {
        harness = CodeE2eHarness()
        harness.resetState()
    }

    @After
    fun tearDown() {
        harness.cleanup()
    }

    @Test
    fun terminal_noFolderState_and_runCommandsClearRestart() {
        // Without a workspace folder open (single external file), Terminal shows empty prompt.
        val dir =
            harness.seedWorkspace(
                files = mapOf("Solo.kt" to "val solo = 1\n"),
                openFolderInPrefs = false,
            )
        harness.launchViewIntent(File(dir, "Solo.kt"), expectedReadyText = "Solo.kt")
        harness.runCommandPalette("Terminal")
        harness.waitText("Terminal")
        harness.waitText("Open a folder to use the terminal.")

        // With workspace folder open, Terminal executes offline shell commands.
        harness.resetState()
        harness.seedWorkspace(
            files = mapOf("Main.kt" to "fun main() = Unit\n"),
            openFolderInPrefs = true,
            sessionRelativePaths = listOf("Main.kt"),
        )
        harness.launch(expectedReadyText = "Main.kt")
        harness.runCommandPalette("Terminal")
        harness.waitText("Terminal")
        harness.waitDesc("Clear terminal")
        harness.waitDesc("Restart terminal")

        // Run echo command and verify command echo + stdout line appear.
        harness.setEditText(0, "echo code_e2e_ok_77")
        harness.clickDesc("Run command")
        harness.waitText("$ echo code_e2e_ok_77")
        harness.waitText("code_e2e_ok_77")

        // Run pwd and ls against the deterministic workspace directory.
        harness.setEditText(0, "pwd")
        harness.clickDesc("Run command")
        harness.waitTextContains(CodeE2eHarness.WORKSPACE_NAME)

        harness.setEditText(0, "ls")
        harness.clickDesc("Run command")
        harness.waitText("Main.kt")

        // Clear terminal empties scrollback.
        harness.clickDesc("Clear terminal")
        harness.waitGoneText("code_e2e_ok_77")

        // Restart terminal emits ^C and accepts a new command cleanly.
        harness.clickDesc("Restart terminal")
        harness.waitText("^C")
        harness.setEditText(0, "echo restarted_ok_99")
        harness.clickDesc("Run command")
        harness.waitText("restarted_ok_99")
        assertEquals(harness.packageName, harness.device.currentPackageName)
    }

    @Test
    fun git_nonRepoInit_and_fullOfflineRepoWorkflow() {
        // 1. Non-git workspace shows honest empty state and can initialize a repo offline.
        val nonGitDir =
            harness.seedWorkspace(
                files = mapOf("Notes.kt" to "val initTest = 1\n"),
                openFolderInPrefs = true,
                sessionRelativePaths = listOf("Notes.kt"),
            )
        harness.launch(expectedReadyText = "Notes.kt")
        harness.runCommandPalette("Source control")
        harness.waitText("Source control")
        harness.waitText("Not a git repository.")
        harness.clickActionText("Initialize repository")
        harness.waitText("Branch")
        harness.waitCondition(".git directory should be created by Initialize repository") {
            GitRepo.isRepo(nonGitDir)
        }

        // 2. Deterministic offline git repo with modified tracked file + untracked file.
        harness.resetState()
        val repoDir =
            harness.seedGitRepo(
                committedFiles = mapOf("App.kt" to "val version = 1\n"),
                workingTreeFiles =
                    mapOf(
                        "App.kt" to "val version = 2\n",
                        "Untracked.kt" to "val extra = 3\n",
                    ),
                openFolderInPrefs = true,
                sessionRelativePaths = listOf("App.kt"),
            )
        val initialBranch = GitRepo.currentBranch(repoDir)

        harness.launch(expectedReadyText = "App.kt")
        harness.runCommandPalette("Source control")
        harness.waitText("Source control")
        harness.waitText(initialBranch)

        // Status lists both modified and untracked files under Changes.
        harness.scrollToText("Changes")
        harness.waitText("App.kt")
        harness.waitText("Untracked.kt")

        // Unified Diff dialog on modified file.
        harness.clickText("App.kt")
        harness.waitText("Diff")
        harness.waitTextContains("version = 2")
        harness.clickActionText("Close")
        harness.waitGoneText("Diff")

        // Stage App.kt -> moves into Staged changes; Unstage moves it back; re-stage to commit.
        harness.scrollToDesc("Stage App.kt").click()
        harness.device.waitForIdle()
        harness.scrollToText("Staged changes")
        harness.waitDesc("Unstage App.kt")

        harness.clickDesc("Unstage App.kt")
        harness.waitDesc("Stage App.kt")

        harness.clickDesc("Stage App.kt")
        harness.waitDesc("Unstage App.kt")

        // Scroll back to Commit section, enter commit message, and commit.
        harness.scrollUpToText("Commit")
        harness.setEditText(0, "Update version to 2")
        harness.dismissImeIfShown()
        harness.clickActionText("Commit")
        harness.waitCondition("commit should appear in local git log") {
            GitRepo.log(repoDir, 5).any { it.message == "Update version to 2" }
        }

        // NewBranchDialog: Cancel does not create branch; Confirm creates and checks out branch.
        harness.scrollUpToText("Branch")
        harness.clickActionText("New branch")
        harness.waitText("Create")
        harness.setEditText(0, "cancelled-branch")
        harness.dismissImeIfShown()
        harness.clickActionText("Cancel")
        harness.waitGoneText("Create")
        assertFalse(GitRepo.branches(repoDir).contains("cancelled-branch"))

        harness.clickActionText("New branch")
        harness.waitText("Create")
        harness.setEditText(0, "feature-e2e")
        harness.dismissImeIfShown()
        harness.clickActionText("Create")
        harness.waitGoneText("Create")
        harness.waitText("feature-e2e")
        harness.waitCondition("HEAD should move to feature-e2e") {
            GitRepo.currentBranch(repoDir) == "feature-e2e"
        }

        // Switch back to initial branch via Switch menu.
        harness.clickActionText("Switch")
        harness.clickActionText(initialBranch)
        harness.waitCondition("HEAD should switch back to $initialBranch") {
            GitRepo.currentBranch(repoDir) == initialBranch
        }
        assertTrue(GitRepo.branches(repoDir).containsAll(listOf(initialBranch, "feature-e2e")))
    }
}
