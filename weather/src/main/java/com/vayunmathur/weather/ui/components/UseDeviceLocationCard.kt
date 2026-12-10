package com.vayunmathur.weather.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import com.vayunmathur.library.ui.IconMyLocation
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.weather.R

/**
 * Pill / extraLarge Surface with a `surfaceBright` background. ListItem:
 * 52 dp circle leading my-location icon, "Use current location" headline,
 * and brief supporting text (switching to "Locating…" while loading).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UseDeviceLocationCard(onClick: () -> Unit, isLoading: Boolean = false) {
    Surface(
        modifier = Modifier.clip(MaterialTheme.shapes.extraLarge),
        onClick = onClick,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceBright,
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
            leadingContent = {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainer, shape = CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    IconMyLocation(
                        tint = if (isLoading) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            },
            content = {
                Text(
                    stringResource(R.string.use_current_location),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                Text(
                    stringResource(
                        if (isLoading) R.string.locating else R.string.detect_your_device_s_current_location_au,
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
        )
    }
}
