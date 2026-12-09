package com.vayunmathur.todo.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.wear.compose.material.MaterialTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class WearTodoUiTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun editScreenPreservesTimedDueWhenUnchangedAndKeepsUnsavedEditsAcrossBackgroundSync() {
        val timedDue = 1_768_921_200_000L
        var liveTitle by mutableStateOf("Flight")
        var livePriority by mutableStateOf(1)
        var savedTitle: String? = null
        var savedDueAt: Long? = -1L
        var savedClearDue: Boolean? = null
        var savedPriority: Int? = null
        var doneCount = 0

        rule.setContent {
            MaterialTheme {
                WearTodoEditContent(
                    syncId = "task-timed",
                    initialTitle = liveTitle,
                    initialDueAt = timedDue,
                    initialPriority = livePriority,
                    onSave = { title, dueAt, clearDue, priority ->
                        savedTitle = title
                        savedDueAt = dueAt
                        savedClearDue = clearDue
                        savedPriority = priority
                    },
                    onDone = { doneCount++ },
                )
            }
        }

        // Change only priority (do NOT touch due-date chips).
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Priority: 3"))
        rule.onNodeWithText("Priority: 3").performClick()

        // Simulate a background sync pushing updated initial* values for the same syncId.
        rule.runOnIdle {
            liveTitle = "Overwritten by background sync"
            livePriority = 0
        }
        rule.waitForIdle()

        // Save: unsaved priority (3) and initial title ("Flight") must survive the background sync,
        // and because due date wasn't touched, dueAt must be null and clearDue must be false.
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Save"))
        rule.onNodeWithText("Save").performClick()
        rule.runOnIdle {
            assertEquals("Flight", savedTitle)
            assertNull(savedDueAt, "unchanged due date must pass dueAt = null")
            assertEquals(false, savedClearDue)
            assertEquals(3, savedPriority)
            assertEquals(1, doneCount)
        }
    }

    @Test
    fun editScreenClearDueSetsClearDueTrueWhenExplicitlySelected() {
        val timedDue = 1_768_921_200_000L
        var savedDueAt: Long? = -1L
        var savedClearDue = false

        rule.setContent {
            MaterialTheme {
                WearTodoEditContent(
                    syncId = "task-clear",
                    initialTitle = "Meeting",
                    initialDueAt = timedDue,
                    initialPriority = 0,
                    onSave = { _, dueAt, clearDue, _ ->
                        savedDueAt = dueAt
                        savedClearDue = clearDue
                    },
                    onDone = {},
                )
            }
        }

        rule.onNode(hasScrollAction()).performScrollToNode(hasText("No due date"))
        rule.onNodeWithText("No due date").performClick()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Save"))
        rule.onNodeWithText("Save").performClick()
        rule.runOnIdle {
            assertNull(savedDueAt)
            assertTrue(savedClearDue)
        }
    }

    @Test
    fun confirmDeleteRendersCancelBeforeDelete() {
        var confirmed = false
        var cancelled = false

        rule.setContent {
            MaterialTheme {
                WearTodoConfirmDeleteContent(
                    onConfirm = { confirmed = true },
                    onCancel = { cancelled = true },
                )
            }
        }

        val cancelBounds = rule.onNodeWithText("Cancel").performScrollTo().getBoundsInRoot()
        val deleteBounds = rule.onNodeWithText("Delete").performScrollTo().getBoundsInRoot()
        assertTrue(
            cancelBounds.top < deleteBounds.top,
            "Cancel ($cancelBounds) must appear above Delete ($deleteBounds)",
        )

        rule.onNodeWithText("Cancel").performScrollTo().performClick()
        rule.runOnIdle {
            assertTrue(cancelled)
            assertFalse(confirmed)
        }
        rule.onNodeWithText("Delete").performScrollTo().performClick()
        rule.runOnIdle {
            assertTrue(confirmed)
        }
    }
}
