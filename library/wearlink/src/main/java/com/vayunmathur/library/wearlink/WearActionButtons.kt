package com.vayunmathur.library.wearlink

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.LocalContentColor
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text

/**
 * Centered filled action button for watch screens. Every tappable action
 * on a watch screen that is a button (not a list/nav chip or a toggle)
 * goes through this: filled container, centered icon+label, watch-width.
 * The leading [icon] is supplied by the caller from `library/ui`
 * (`IconMobileArrowRight()` for open-on-phone, `IconDelete()` for delete)
 * so this transport library stays free of the phone icon set.
 *
 * Theming (owner rule): the container follows the watch Material theme
 * (`primary`/`onPrimary` by default) and the delete button alone stays
 * red (`error` container, white content). Both Wear Material and Material 3
 * `LocalContentColor` are provided with [contentColor] so icons from
 * `library/ui` (which read Material 3's `LocalContentColor`) and Wear
 * components always match the label text; never hard-code a tint.
 * Pass a real icon wherever the generated icon set has a fitting glyph:
 * watch action buttons are icon+label pairs, not text-only.
 *
 * Detail-screen ordering (owner rule): content-specific actions first,
 * then "Open on phone" as the last button, with only the red Delete
 * button allowed directly after it. Nothing follows Delete.
 */
@Composable
fun WearFilledButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
    containerColor: Color = MaterialTheme.colors.primary,
    contentColor: Color = MaterialTheme.colors.onPrimary,
) {
    Button(
        onClick = onClick,
        colors =
            ButtonDefaults.buttonColors(
                backgroundColor = containerColor,
                contentColor = contentColor,
            ),
        modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp).height(48.dp),
    ) {
        CompositionLocalProvider(
            LocalContentColor provides contentColor,
            androidx.compose.material3.LocalContentColor provides contentColor,
        ) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            ) {
                if (icon != null) {
                    icon()
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = label,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Red filled delete button: leading delete icon, centered, below open-on-phone. */
@Composable
fun WearDeleteButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
) {
    WearFilledButton(
        label = label,
        onClick = onClick,
        modifier = modifier,
        icon = icon,
        containerColor = MaterialTheme.colors.error,
        contentColor = Color.White,
    )
}

/**
 * Bottom "Open on phone" filled button in a [ScalingLazyListScope]: the last
 * button on a detail screen (Delete, when present, goes directly after it via
 * [wearDeleteItem]).
 */
fun ScalingLazyListScope.wearOpenOnPhoneItem(
    onClick: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
    label: String = "Open on phone",
) {
    item {
        WearFilledButton(label = label, onClick = onClick, icon = icon)
    }
}

/**
 * Bottom red delete filled button in a [ScalingLazyListScope], directly below
 * open-on-phone; nothing may follow it on a detail screen.
 */
fun ScalingLazyListScope.wearDeleteItem(
    label: String,
    onClick: () -> Unit,
    icon: (@Composable () -> Unit)? = null,
) {
    item {
        WearDeleteButton(label = label, onClick = onClick, icon = icon)
    }
}

/**
 * Conduit path every merged app uses for the open-on-phone handoff.
 * The phone counterpart opens its main activity (deep-linking to
 * [entityId] when it understands it). Body is the entity id, or empty.
 */
const val WEAR_OPEN_ON_PHONE_PATH_SUFFIX: String = "/open-on-phone"
