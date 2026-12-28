package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.data.CHASSIS
import com.vayunmathur.games.kart.data.GLIDERS
import com.vayunmathur.games.kart.data.KartBuild
import com.vayunmathur.games.kart.data.KartBuildStats
import com.vayunmathur.games.kart.data.TIRES
import com.vayunmathur.games.kart.platform.KartGameActions
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private val BUILDER_PILL_HEIGHT = 24.dp
private val STAT_LABEL_WIDTH = 56.dp

/**
 * Driver & Vehicle Builder panel: 4x4 grid of 16 drivers (15 original Scraplanders characters
 * + My Yuu), 4 chassis bodies, 4 tire sets, 3 gliders, and 5 live physics stat bars
 * (Speed, Acceleration, Weight, Handling, Traction).
 */
@Composable
fun KartBuilderPanel(
    build: KartBuild,
    actions: KartGameActions,
    modifier: Modifier = Modifier,
    activeYuuName: String? = null,
) {
    val stats = build.stats()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    RoundedCornerShape(Spacing.sm),
                ).padding(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            stringResource(R.string.builder_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        KartDriverGrid(
            selectedDriverId = build.driver.id,
            onSelectDriver = actions::selectDriver,
            activeYuuName = activeYuuName,
        )
        BuilderPartRow(
            label = stringResource(R.string.builder_chassis),
            items = CHASSIS.map { it.id to it.name },
            selectedId = build.chassis.id,
            onSelect = actions::selectChassis,
        )
        BuilderPartRow(
            label = stringResource(R.string.builder_tires),
            items = TIRES.map { it.id to it.name },
            selectedId = build.tires.id,
            onSelect = actions::selectTires,
        )
        BuilderPartRow(
            label = stringResource(R.string.builder_glider),
            items = GLIDERS.map { it.id to it.name },
            selectedId = build.glider.id,
            onSelect = actions::selectGlider,
        )
        StatBarsBlock(stats = stats)
    }
}

@Composable
private fun BuilderPartRow(
    label: String,
    items: List<Pair<Int, String>>,
    selectedId: Int,
    onSelect: (Int) -> Unit,
) {
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        items.forEach { (id, name) ->
            BuilderPill(
                label = name,
                isSelected = id == selectedId,
                onClick = { onSelect(id) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun StatBarsBlock(stats: KartBuildStats) {
    Column(Modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        StatBarRow(stringResource(R.string.stat_speed), stats.speed)
        StatBarRow(stringResource(R.string.stat_accel), stats.acceleration)
        StatBarRow(stringResource(R.string.stat_weight), stats.weight)
        StatBarRow(stringResource(R.string.stat_handling), stats.handling)
        StatBarRow(stringResource(R.string.stat_traction), stats.traction)
    }
}

@Composable
private fun StatBarRow(
    label: String,
    value: Float,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(STAT_LABEL_WIDTH),
        )
        LinearProgressIndicator(
            progress = { value.coerceIn(0f, 1f) },
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        )
    }
}

@Composable
private fun BuilderPill(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(Spacing.xs)
    val bg =
        if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
        }
    val fg =
        if (isSelected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    val borderColor =
        when {
            isFocused -> MaterialTheme.colorScheme.onSurface
            isSelected -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.outlineVariant
        }
    val borderWidth = if (isFocused) 2.dp else 1.dp
    Box(
        modifier =
            modifier
                .heightIn(min = BUILDER_PILL_HEIGHT)
                .clip(shape)
                .background(bg, shape)
                .border(borderWidth, borderColor, shape)
                .onFocusChanged { isFocused = it.isFocused }
                .semantics { selected = isSelected }
                .clickable(role = Role.Tab, onClick = onClick)
                .padding(horizontal = 4.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
