package com.vayunmathur.youpipe.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DropdownMenu
import com.vayunmathur.library.ui.DropdownMenuItem
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconArrowDropDown
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.SettingsSection
import com.vayunmathur.library.ui.SettingsSwitchRow
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.youpipe.R
import com.vayunmathur.youpipe.Route
import com.vayunmathur.youpipe.domain.SegmentAction
import com.vayunmathur.youpipe.platform.YouPipeViewModel
import com.vayunmathur.youpipe.platform.YouPipeViewModel.Companion.ALL_SPONSOR_CATEGORIES
import com.vayunmathur.youpipe.platform.YouPipeViewModel.Companion.SPONSOR_CATEGORY_LABELS

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SponsorBlockSettingsPage(
    backStack: NavBackStack<Route>,
    ypvm: YouPipeViewModel,
) {
    val aiSponsorEnabled by ypvm.aiSponsorEnabled.collectAsState()
    val segmentActions by ypvm.segmentActions.collectAsState()
    val clickbaitEnabled by ypvm.clickbaitEnabled.collectAsState()
    val clickbaitHide by ypvm.clickbaitHide.collectAsState()

    AppScaffold(
        title = stringResource(R.string.settings_sponsorblock),
        backStack = backStack,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            SettingsSection(title = stringResource(R.string.label_ai_sponsor)) {
                SettingsSwitchRow(
                    title = stringResource(R.string.label_ai_sponsor),
                    supportingText = stringResource(R.string.label_ai_sponsor_description),
                    checked = aiSponsorEnabled,
                    onCheckedChange = { ypvm.setAiSponsorEnabled(it) },
                )
                ALL_SPONSOR_CATEGORIES.forEach { category ->
                    SegmentActionRow(
                        title = SPONSOR_CATEGORY_LABELS[category] ?: category,
                        action = segmentActions[category] ?: SegmentAction.OFF,
                        enabled = aiSponsorEnabled,
                        onSelect = { ypvm.setSegmentAction(category, it) },
                    )
                }
            }
            SettingsSection(title = stringResource(R.string.label_clickbait)) {
                SettingsSwitchRow(
                    title = stringResource(R.string.label_clickbait),
                    supportingText = stringResource(R.string.label_clickbait_description),
                    checked = clickbaitEnabled,
                    onCheckedChange = { ypvm.setClickbaitEnabled(it) },
                )
                SettingsSwitchRow(
                    title = stringResource(R.string.label_clickbait_hide),
                    supportingText = stringResource(R.string.label_clickbait_hide_description),
                    checked = clickbaitHide,
                    onCheckedChange = { ypvm.setClickbaitHide(it) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SegmentActionRow(
    title: String,
    action: SegmentAction,
    enabled: Boolean,
    onSelect: (SegmentAction) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val labelRes = when (action) {
        SegmentAction.SKIP -> R.string.ai_action_skip
        SegmentAction.NOTIFY -> R.string.ai_action_notify
        SegmentAction.OFF -> R.string.ai_action_off
    }
    Box {
        ListItem(
            content = { Text(title) },
            supportingContent = { Text(stringResource(labelRes)) },
            trailingContent = { IconArrowDropDown() },
            modifier = Modifier.clickable(enabled = enabled) { expanded = true },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            SegmentAction.entries.forEach { candidate ->
                val candidateRes = when (candidate) {
                    SegmentAction.SKIP -> R.string.ai_action_skip
                    SegmentAction.NOTIFY -> R.string.ai_action_notify
                    SegmentAction.OFF -> R.string.ai_action_off
                }
                DropdownMenuItem(
                    text = { Text(stringResource(candidateRes)) },
                    onClick = { onSelect(candidate); expanded = false },
                )
            }
        }
    }
}
