package com.vayunmathur.library.ui

import android.hardware.SensorManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Semantics added by the shared-component a11y batch. */
@RunWith(RobolectricTestRunner::class)
class A11ySemanticsSliceTest {

    @get:Rule val rule = createComposeRule()

    @Test fun appScaffoldTitleIsAHeading() {
        rule.setContent {
            AppScaffold(title = "Inbox", scrollBehavior = appBarScrollBehavior()) {
                Text("Body")
            }
        }
        rule.onNodeWithText("Inbox").assert(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
        )
    }

    @Test fun labeledFieldErrorIsAssociatedWhenErrorWithSupportingText() {
        rule.setContent {
            LabeledTextField(
                value = "bad",
                onValueChange = {},
                label = "Field",
                isError = true,
                supportingText = "Must not be empty",
            )
        }
        rule.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Error),
        ).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "Must not be empty"),
        )
    }

    @Test fun labeledFieldWithoutErrorHasNoErrorSemantics() {
        rule.setContent {
            LabeledTextField(
                value = "fine",
                onValueChange = {},
                label = "Field",
                supportingText = "A helpful hint",
            )
        }
        val errors = rule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Error),
        ).fetchSemanticsNodes()
        assertTrue(errors.isEmpty(), "unexpected Error semantics: $errors")
    }

    @Test fun confirmDialogMovesFocusToDialogOnOpen() {
        rule.setContent {
            ConfirmDialog(
                title = "Delete?",
                confirmLabel = "Delete",
                onConfirm = {},
                onDismiss = {},
                dismissLabel = "Cancel",
            )
        }
        rule.waitForIdle()
        // The dialog is announced by its pane title, and initial focus lands
        // inside it on the safe (dismiss) button, not on whatever opened it.
        rule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Delete?"),
        ).assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertIsFocused()
    }

    @Test fun loadingMessageIsAPoliteLiveRegion() {
        rule.setContent { LoadingState(message = "Fetching things") }
        rule.onNodeWithText("Fetching things").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
    }

    @Test fun swipeRowExposesCustomAccessibilityActions() {
        var deleted = 0
        rule.setContent {
            SwipeActionsBox(
                accessibilityActions = listOf(
                    CustomAccessibilityAction("Delete row") { deleted++; true },
                ),
            ) {
                Box(Modifier.fillMaxWidth().height(56.dp).testTag("swipe-area")) {
                    Text("swipe-row")
                }
            }
        }
        val node = rule.onNodeWithText("swipe-row").fetchSemanticsNode()
        val actions = node.config[SemanticsActions.CustomActions]
        assertEquals(listOf("Delete row"), actions.map { it.label })
        assertTrue(actions.single().action())
        assertEquals(1, deleted)
    }

    @Test fun sharedSnackbarHostIsAPoliteLiveRegion() {
        val host = SnackbarHostState()
        rule.setContent {
            SnackbarHost(hostState = host)
            LaunchedEffect(Unit) { host.showSnackbar("hello-snack") }
        }
        rule.waitForIdle()
        rule.onNodeWithText("hello-snack").assertIsDisplayed()
        val liveRegions = rule.onAllNodes(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        ).fetchSemanticsNodes()
        assertTrue(liveRegions.isNotEmpty(), "no Polite live region around the snackbar")
    }

    @Test fun messengerDefaultsToLongWithoutAnAction() {
        val host = SnackbarHostState()
        val messenger = Messenger(CoroutineScope(Dispatchers.Unconfined), host)
        messenger.show("queued-message")
        val data = host.currentSnackbarData
        assertTrue(data != null, "messenger did not queue a snackbar")
        assertEquals(SnackbarDuration.Long, data.visuals.duration)
        data.dismiss()
    }

    @Test fun swipeRowWithoutActionsKeepsContentUnmerged() {
        // Default (empty) actions must not change existing rows: the content
        // text stays its own node and no custom actions are advertised.
        rule.setContent {
            SwipeActionsBox {
                Box(Modifier.fillMaxWidth().height(56.dp)) { Text("plain-row") }
            }
        }
        rule.onNodeWithText("plain-row").assertIsDisplayed()
        val withActions = rule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions),
        ).fetchSemanticsNodes()
        assertTrue(withActions.isEmpty())
    }

    @Test fun multiCategoryPickerOpenerIsANamedCollapsedButtonNotAToggle() {
        rule.setContent {
            MultiCategoryPicker(
                label = "Tags",
                selected = listOf("a"),
                available = listOf("a", "b"),
                itemLabel = { it },
                onAdd = {},
                onRemove = {},
            )
        }
        // The opener is the one node named after the field: a Button whose
        // state description carries the collapsed/expanded state. Before the
        // fix it was an unnamed ToggleableState=Off toggleable, which TalkBack
        // mislabels as a switch/checkbox.
        val opener = rule.onNode(hasContentDescription("Tags")).fetchSemanticsNode()
        assertEquals(Role.Button, opener.config[SemanticsProperties.Role])
        assertEquals("Collapsed", opener.config[SemanticsProperties.StateDescription])
        assertTrue(
            SemanticsProperties.ToggleableState !in opener.config,
            "opener must not be toggleable: ${opener.config}",
        )
        assertTrue(SemanticsActions.OnClick in opener.config, "opener must be clickable")
        // Nothing in the whole field poses as a toggle any more.
        val toggles = rule.onAllNodes(isToggleable()).fetchSemanticsNodes()
        assertTrue(toggles.isEmpty(), "unexpected toggleables: $toggles")
    }

    @Test fun multiCategoryPickerOpenerExpandsOnClickAndPicks() {
        var added: String? = null
        rule.setContent {
            MultiCategoryPicker(
                label = "Tags",
                selected = emptyList(),
                available = listOf("a", "b"),
                itemLabel = { it },
                onAdd = { added = it },
                onRemove = {},
            )
        }
        rule.onNode(hasContentDescription("Tags")).performClick()
        // While the menu is open the opener itself reports Expanded, so the
        // state change is announced on the control that caused it.
        val open = rule.onNode(hasContentDescription("Tags")).fetchSemanticsNode()
        assertEquals("Expanded", open.config[SemanticsProperties.StateDescription])
        rule.onNodeWithText("b").performClick()
        assertEquals("b", added)
        // Choosing closes the menu, so the opener collapses again.
        val closed = rule.onNode(hasContentDescription("Tags")).fetchSemanticsNode()
        assertEquals("Collapsed", closed.config[SemanticsProperties.StateDescription])
    }

    @Test fun multiCategoryPickerChipsKeepTheirOwnRemoveSemantics() {
        var removed: String? = null
        rule.setContent {
            MultiCategoryPicker(
                label = "Tags",
                selected = listOf("a"),
                available = listOf("a", "b"),
                itemLabel = { it },
                onAdd = {},
                onRemove = { removed = it },
            )
        }
        // The chip is its own node, not merged into the opener: the opener
        // carries no chip text, and tapping the chip removes it.
        val opener = rule.onNode(hasContentDescription("Tags")).fetchSemanticsNode()
        val openerTexts = if (SemanticsProperties.Text in opener.config) {
            opener.config[SemanticsProperties.Text].map { it.text }
        } else {
            emptyList()
        }
        assertTrue("a" !in openerTexts, "chip leaked into opener node: $openerTexts")
        rule.onNodeWithText("a").performClick()
        assertEquals("a", removed)
    }

    @Test fun settingsSectionTitleIsAHeading() {
        rule.setContent {
            SettingsSection(title = "General") {
                SettingsRow(title = "Row")
            }
        }
        rule.onNodeWithText("General").assert(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
        )
    }

    @Test fun settingsRadioRowMeetsMinimumTouchTarget() {
        rule.setContent {
            SettingsRadioRow(label = "Choice A", selected = true, onSelect = {})
        }
        rule.onNodeWithText("Choice A").assertHeightIsAtLeast(48.dp)
    }

    @Test fun settingsSliderExposesTitleContentDescription() {
        rule.setContent {
            SettingsSliderRow(title = "Volume", value = 0.5f, onValueChange = {})
        }
        rule.onNode(hasContentDescription("Volume")).assertIsDisplayed()
    }

    @Test fun settingsColorChoiceHasRadioRoleAndContentDescription() {
        rule.setContent {
            SettingsPage(title = "Settings") {
                ColorChoice(
                    title = "Accent",
                    selected = Color.Red,
                    options = listOf(Color.Red, Color.Blue),
                    onSelect = {},
                )
            }
        }
        val first = rule.onNode(hasContentDescription("Accent, option 1"))
        first.assertIsDisplayed()
        first.assertHeightIsAtLeast(48.dp)
        assertEquals(Role.RadioButton, first.fetchSemanticsNode().config[SemanticsProperties.Role])
    }

    @Test fun addToListDialogMergesCheckboxWithRow() {
        rule.setContent {
            AddToListDialog(
                title = "Playlists",
                options = listOf("Favorites"),
                itemLabel = { it },
                confirmLabel = "OK",
                dismissLabel = "Cancel",
                onConfirm = {},
                onDismiss = {},
            )
        }
        val row = rule.onNodeWithText("Favorites").fetchSemanticsNode()
        assertEquals(Role.Checkbox, row.config[SemanticsProperties.Role])
        assertTrue(SemanticsProperties.ToggleableState in row.config)
        assertEquals(1, rule.onAllNodes(isToggleable()).fetchSemanticsNodes().size)
    }

    @Test fun errorStateTitleIsAPoliteLiveRegion() {
        rule.setContent { ErrorState(title = "Load failed", message = "Try again") }
        rule.onNodeWithText("Load failed").assert(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
    }

    @Test fun compassCalibrationBannerIsAPoliteLiveRegion() {
        rule.setContent {
            CompassCalibrationBanner(accuracy = SensorManager.SENSOR_STATUS_ACCURACY_LOW)
        }
        val liveRegions =
            rule
                .onAllNodes(
                    SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
                ).fetchSemanticsNodes()
        assertTrue(liveRegions.isNotEmpty(), "expected Polite live region on CompassCalibrationBanner")
    }
}
