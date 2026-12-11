package com.vayunmathur.logviewer.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.vayunmathur.library.ui.FloatingActionButtonMenu
import com.vayunmathur.library.ui.FloatingActionButtonMenuItem
import com.vayunmathur.library.ui.IconClose
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.ToggleFloatingActionButton
import com.vayunmathur.logviewer.R
import com.vayunmathur.library.ui.R as UiR

/** Copy, Share, and Save actions opening upward from one expandable share FAB. */
@Composable
internal fun ShareFabMenu(
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    val menuState =
        stringResource(
            if (open) R.string.share_menu_expanded else R.string.share_menu_collapsed,
        )
    BackHandler(enabled = open) { open = false }
    FloatingActionButtonMenu(
        expanded = open,
        button = {
            ToggleFloatingActionButton(
                checked = open,
                onCheckedChange = { open = it },
                modifier = Modifier.semantics { stateDescription = menuState },
            ) {
                if (open) IconClose() else IconShare()
            }
        },
    ) {
        FloatingActionButtonMenuItem(
            onClick = {
                open = false
                onCopy()
            },
            text = { Text(stringResource(UiR.string.copy)) },
            icon = { IconCopy() },
        )
        FloatingActionButtonMenuItem(
            onClick = {
                open = false
                onShare()
            },
            text = { Text(stringResource(UiR.string.share)) },
            icon = { IconShare() },
        )
        FloatingActionButtonMenuItem(
            onClick = {
                open = false
                onSave()
            },
            text = { Text(stringResource(UiR.string.save)) },
            icon = { IconSave() },
        )
    }
}
