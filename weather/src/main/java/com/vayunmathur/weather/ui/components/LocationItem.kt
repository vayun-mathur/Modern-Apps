package com.vayunmathur.weather.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconMyLocation
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.weather.R
import com.vayunmathur.weather.data.SavedLocation
import com.vayunmathur.weather.domain.WeatherCondition
import com.vayunmathur.weather.domain.weatherConditionForCode

/**
 * Direct port of WeatherMaster's `LocationItem`. Pill or extraLarge
 * `Surface` (selected = extraLarge + primaryContainer; otherwise =
 * CircleShape + surfaceBright). `combinedClickable` on the surface for
 * tap (select) + long-press (open delete sheet). Leading: 52 dp
 * `surfaceContainer` circle with a weather icon. Trailing: small device
 * marker icon when this row is the device-location row.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun LocationItem(
    location: SavedLocation,
    description: String,
    currentWeatherCode: Int?,
    isDay: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    dragHandle: (@Composable () -> Unit)? = null,
) {
    val containerColor =
        if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceBright
        }
    val contentColor =
        if (isSelected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        }
    val shape = if (isSelected) MaterialTheme.shapes.extraLarge else CircleShape

    val condition = currentWeatherCode?.let { weatherConditionForCode(it) } ?: WeatherCondition.Unknown
    val conditionLabel = stringResource(condition.label)
    val optionsLabel = stringResource(R.string.location_options)

    Surface(
        modifier =
            modifier
                .clip(shape)
                .semantics { selected = isSelected }
                .combinedClickable(
                    onClick = onClick,
                    onLongClick = onLongClick,
                    onLongClickLabel = optionsLabel,
                ),
        shape = shape,
        color = containerColor,
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = containerColor),
            leadingContent = {
                Box(
                    modifier =
                        Modifier
                            .size(52.dp)
                            .background(MaterialTheme.colorScheme.surfaceContainer, shape = CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    WeatherIconBox(
                        icon = condition.iconContent(isDay),
                        size = 34.dp,
                        tint = MaterialTheme.colorScheme.onSurface,
                        contentDescription = conditionLabel,
                    )
                }
            },
            overlineContent =
                if (location.isCurrent) {
                    {
                        Text(
                            stringResource(R.string.current_location),
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    null
                },
            content = {
                Text(
                    location.name,
                    color = contentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            supportingContent = {
                Text(
                    description,
                    color =
                        if (isSelected) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            trailingContent = {
                if (dragHandle != null) {
                    dragHandle()
                } else if (location.isCurrent) {
                    IconMyLocation(
                        tint = contentColor,
                    )
                }
            },
        )
    }
}
