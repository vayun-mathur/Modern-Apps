package com.vayunmathur.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconDragHandle
import com.vayunmathur.library.ui.IconHome
import com.vayunmathur.library.ui.IconPackage
import com.vayunmathur.library.ui.IconSettings
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedFloat
import com.vayunmathur.launcher.platform.TvHomeState

/**
 * The utility row: App Store, Add app, Reorder and Settings as first-class
 * tiles on the same six-column grid as the app banners and inputs. Settings
 * opens the TV's system settings and disables when none resolves. The
 * "Make default home" tile only appears while this launcher is not the
 * default home.
 */
@Composable
fun TvActionsRow(
    state: TvHomeState,
    onOpenAppStore: () -> Unit,
    onOpenAddMenu: () -> Unit,
    onToggleReorder: () -> Unit,
    onOpenSettings: () -> Unit,
    onRequestHomeRole: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(TvHomeDesign.TileGap),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (state.showAppStore) {
            TvActionTile(label = "App Store", onClick = onOpenAppStore, modifier = Modifier.weight(1f)) {
                IconPackage(modifier = Modifier.size(30.dp), tint = Color.White)
            }
        }
        TvActionTile(
            label = "Add app",
            onClick = onOpenAddMenu,
            enabled = !state.loading,
            modifier = Modifier.weight(1f),
        ) {
            IconAdd(modifier = Modifier.size(30.dp), tint = Color.White)
        }
        TvActionTile(
            label = if (state.reorderArmed) "Done" else "Reorder",
            onClick = onToggleReorder,
            enabled = !state.loading,
            modifier = Modifier.weight(1f),
        ) {
            if (state.reorderArmed) {
                IconCheck(modifier = Modifier.size(30.dp), tint = Color.White)
            } else {
                IconDragHandle(modifier = Modifier.size(30.dp), tint = Color.White)
            }
        }
        TvActionTile(
            label = "Settings",
            onClick = onOpenSettings,
            enabled = state.systemSettingsAvailable,
            modifier = Modifier.weight(1f),
        ) {
            IconSettings(modifier = Modifier.size(30.dp), tint = Color.White)
        }
        if (!state.isDefaultHome && !state.loading) {
            TvActionTile(label = "Make default home", onClick = onRequestHomeRole, modifier = Modifier.weight(1f)) {
                IconHome(modifier = Modifier.size(30.dp), tint = Color.White)
            }
        }
        val shown = (if (state.showAppStore) 1 else 0) + 3 +
            (if (!state.isDefaultHome && !state.loading) 1 else 0)
        repeat((6 - shown).coerceAtLeast(0)) {
            Box(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun TvActionTile(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale = animatedFloat(if (focused) TvHomeDesign.FocusScale else 1f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .height(TvHomeDesign.ActionTileHeight)
            .graphicsLayer { scaleX = scale; scaleY = scale; alpha = if (enabled) 1f else 0.38f }
            .then(
                if (focused) Modifier.shadow(14.dp, MaterialTheme.shapes.largeIncreased) else Modifier,
            )
            .clip(MaterialTheme.shapes.largeIncreased)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            // Constant geometry in both states: the focused ring's 3dp + 3dp padding +
            // 3dp layers are always present (transparent when unfocused, only the faint
            // 1dp edge shows), so gaining focus never remeasures this tile or its row
            // neighbours — previously the focused-only padding(3.dp) shrank the content
            // box on every D-pad move across the row.
            .border(1.dp, Color(0x22FFFFFF), MaterialTheme.shapes.largeIncreased)
            .border(
                width = 3.dp,
                color = if (focused) Color.Black else Color.Transparent,
                shape = MaterialTheme.shapes.largeIncreased,
            )
            .padding(3.dp)
            .border(
                width = 3.dp,
                color = if (focused) Color.White else Color.Transparent,
                shape = MaterialTheme.shapes.largeIncreased,
            )
            .onFocusChanged { focused = it.isFocused }
            .semantics(mergeDescendants = true) {}
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
    ) {
        icon()
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 10.dp),
        )
    }
}
