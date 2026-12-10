package com.vayunmathur.launcher.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.vayunmathur.launcher.R
import com.vayunmathur.launcher.domain.InstallingApp
import com.vayunmathur.launcher.domain.WatchApp
import com.vayunmathur.launcher.domain.WearLauncherSpec
import com.vayunmathur.library.ui.IconApps

/** One stock grid cell: circular icon button, label only as content description. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WearGridCell(
    app: WatchApp,
    iconSize: androidx.compose.ui.unit.Dp,
    themedMono: Boolean = false,
    changeTick: Int = 0,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val density = LocalDensity.current
    val iconPx = with(density) { iconSize.toPx() }.toInt().coerceAtLeast(1)
    val icon = rememberWearIcon(app.packageName, iconPx, themedMono, changeTick)
    val interaction = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(iconSize)
            .clip(CircleShape)
            .background(if (icon != null) Color(icon.second) else MaterialTheme.colors.surface)
            .semantics { contentDescription = app.label }
            .combinedClickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
    ) {
        icon?.let { (bitmap, _) ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** Installing-app promise cell: stock alpha 0.54 with a 28dp inner glyph. */
@Composable
internal fun WearPromiseCell(app: InstallingApp, iconSize: androidx.compose.ui.unit.Dp) {
    val installingLabel = stringResource(R.string.wear_installing)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(iconSize)
            .clip(CircleShape)
            .background(MaterialTheme.colors.surface)
            .alpha(WearLauncherSpec.PROMISE_ICON_ALPHA)
            .semantics { contentDescription = "${app.label}, $installingLabel" },
    ) {
        IconApps(
            modifier = Modifier.size(WearLauncherSpec.PROMISE_ICON_INNER_SIZE_DP.dp),
            tint = MaterialTheme.colors.onSurface,
        )
    }
}

/** One stock list-mode chip row: 36dp icon, label, 16dp side padding. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WearListRow(
    app: WatchApp,
    themedMono: Boolean = false,
    changeTick: Int = 0,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    WearListRowShell(label = app.label, onClick = onClick, onLongClick = onLongClick) {
        val density = LocalDensity.current
        val iconPx = with(density) { WearLauncherSpec.LIST_ICON_SIZE_DP.dp.toPx() }.toInt().coerceAtLeast(1)
        val icon = rememberWearIcon(app.packageName, iconPx, themedMono, changeTick)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(WearLauncherSpec.LIST_ICON_SIZE_DP.dp)
                .clip(CircleShape)
                .background(if (icon != null) Color(icon.second) else MaterialTheme.colors.surface),
        ) {
            icon?.let { (bitmap, _) ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(WearLauncherSpec.LIST_ICON_SIZE_DP.dp),
                )
            }
        }
    }
}

/** Installing-app promise chip row (stock chip alpha/inner-size evidence). */
@Composable
internal fun WearPromiseRow(app: InstallingApp) {
    val installingLabel = stringResource(R.string.wear_installing)
    WearListRowShell(
        label = app.label,
        onClick = {},
        onLongClick = {},
        clickable = false,
        labelSuffix = installingLabel,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(WearLauncherSpec.LIST_ICON_SIZE_DP.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colors.surface)
                .alpha(WearLauncherSpec.PROMISE_ICON_ALPHA),
        ) {
            IconApps(
                modifier = Modifier.size(WearLauncherSpec.PROMISE_ICON_INNER_SIZE_DP.dp),
                tint = MaterialTheme.colors.onSurface,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WearListRowShell(
    label: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    clickable: Boolean = true,
    labelSuffix: String? = null,
    icon: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val clickModifier = if (clickable) {
        Modifier.combinedClickable(
            interactionSource = interaction,
            indication = LocalIndication.current,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    } else {
        Modifier
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(WearLauncherSpec.LIST_ROW_HEIGHT_DP.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colors.surface)
            .semantics { contentDescription = if (labelSuffix == null) label else "$label, $labelSuffix" }
            .then(clickModifier)
            .padding(horizontal = WearLauncherSpec.LIST_CHIP_SIDE_PADDING_DP.dp),
    ) {
        icon()
        Text(
            text = label,
            style = MaterialTheme.typography.button,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
    }
}

