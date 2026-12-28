package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.ALL_DRIVERS
import com.vayunmathur.games.kart.data.KartDriver
import com.vayunmathur.games.kart.data.WeightClass
import com.vayunmathur.games.kart.data.YUU_DRIVER_ID
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private const val GRID_COLUMNS = 4
private const val LUMINANCE_THRESHOLD = 0.45f
private val TILE_BADGE_SIZE = 22.dp
private val PROFILE_BADGE_SIZE = 32.dp

/**
 * 4x4 Driver Select grid (15 original Scraplanders characters + My Yuu in slot 16)
 * paired with a live selected-driver profile card (Name, Species, Weight Class, and lore bio).
 * Supports touch and TV D-pad navigation with clear selection and focus rings.
 */
@Composable
fun KartDriverGrid(
    selectedDriverId: Int,
    onSelectDriver: (Int) -> Unit,
    modifier: Modifier = Modifier,
    activeYuuName: String? = null,
) {
    val selectedDriver = ALL_DRIVERS.firstOrNull { it.id == selectedDriverId } ?: ALL_DRIVERS.first()
    val yuuLabel =
        if (!activeYuuName.isNullOrBlank()) {
            stringResource(R.string.builder_my_yuu_named, activeYuuName)
        } else {
            stringResource(R.string.builder_my_yuu)
        }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(
            text = stringResource(R.string.builder_driver),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Column(
            modifier = Modifier.fillMaxWidth().focusGroup(),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            ALL_DRIVERS.chunked(GRID_COLUMNS).forEach { rowDrivers ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    rowDrivers.forEach { driver ->
                        val label = if (driver.id == YUU_DRIVER_ID) yuuLabel else driver.name
                        DriverTile(
                            driver = driver,
                            displayName = label,
                            isSelected = driver.id == selectedDriver.id,
                            onClick = { onSelectDriver(driver.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
        val selectedLabel = if (selectedDriver.id == YUU_DRIVER_ID) yuuLabel else selectedDriver.name
        SelectedDriverCard(driver = selectedDriver, displayName = selectedLabel)
    }
}

@Composable
private fun DriverTile(
    driver: KartDriver,
    displayName: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    val accent = Color(driver.accentArgb)
    val shape = RoundedCornerShape(Spacing.xs)
    val bg =
        when {
            isSelected -> accent.copy(alpha = 0.24f)
            isFocused -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
        }
    val borderColor =
        when {
            isFocused -> MaterialTheme.colorScheme.onSurface
            isSelected -> accent
            else -> MaterialTheme.colorScheme.outlineVariant
        }
    val borderWidth = if (isSelected || isFocused) 2.dp else 1.dp
    val weightLabel = weightClassLabel(driver.weightClass)
    val tileDesc = stringResource(R.string.builder_driver_tile_desc, displayName, driver.species, weightLabel)

    Column(
        modifier =
            modifier
                .clip(shape)
                .background(bg, shape)
                .border(borderWidth, borderColor, shape)
                .onFocusChanged { isFocused = it.isFocused }
                .semantics(mergeDescendants = true) {
                    selected = isSelected
                    contentDescription = tileDesc
                }.clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DriverAvatarBadge(driver = driver, size = TILE_BADGE_SIZE)
            Box(
                modifier =
                    Modifier
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f),
                            RoundedCornerShape(4.dp),
                        ).padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = weightClassShortBadge(driver.weightClass),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        Text(
            text = displayName,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color =
                if (isSelected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SelectedDriverCard(
    driver: KartDriver,
    displayName: String,
) {
    val accent = Color(driver.accentArgb)
    val shape = RoundedCornerShape(Spacing.xs)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(accent.copy(alpha = 0.14f), shape)
                .border(1.dp, accent.copy(alpha = 0.7f), shape)
                .padding(horizontal = Spacing.xs, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DriverAvatarBadge(driver = driver, size = PROFILE_BADGE_SIZE)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.builder_driver_meta, displayName, driver.species),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Box(
                    modifier =
                        Modifier
                            .background(accent.copy(alpha = 0.25f), RoundedCornerShape(4.dp))
                            .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = weightClassLabel(driver.weightClass),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = driver.bio,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DriverAvatarBadge(
    driver: KartDriver,
    size: Dp,
) {
    val accent = Color(driver.accentArgb)
    val secondary = Color(driver.secondaryArgb)
    val ink = if (accent.luminance() > LUMINANCE_THRESHOLD) Color(0xFF101318) else Color.White
    Box(
        modifier =
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(accent, CircleShape)
                .border(1.5.dp, secondary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = driver.monogram,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.ExtraBold,
            color = ink,
            maxLines = 1,
        )
    }
}

@Composable
private fun weightClassLabel(weightClass: WeightClass): String =
    when (weightClass) {
        WeightClass.LIGHT -> stringResource(R.string.weight_light)
        WeightClass.MEDIUM -> stringResource(R.string.weight_medium)
        WeightClass.HEAVY -> stringResource(R.string.weight_heavy)
    }

@Composable
private fun weightClassShortBadge(weightClass: WeightClass): String =
    when (weightClass) {
        WeightClass.LIGHT -> stringResource(R.string.weight_badge_light)
        WeightClass.MEDIUM -> stringResource(R.string.weight_badge_medium)
        WeightClass.HEAVY -> stringResource(R.string.weight_badge_heavy)
    }
