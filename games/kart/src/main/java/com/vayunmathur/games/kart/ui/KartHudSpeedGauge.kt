package com.vayunmathur.games.kart.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import com.vayunmathur.games.kart.R
import com.vayunmathur.games.kart.platform.KartHudTelemetry
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text

private val DRIFT_BLUE = Color(0xFF29B6F6)
private val DRIFT_ORANGE = Color(0xFFFF9800)
private val DRIFT_PURPLE = Color(0xFFD500F9)
private val STAR_GOLD = Color(0xFFFFD54F)
private val BOOST_FLAME = Color(0xFFFF5722)

/**
 * Live speedometer + 3-tier Drift Mini-Turbo (Blue -> Orange -> Purple Ultra) / Boost / Star /
 * Turbo Missile gauge row rendered inside [KartRaceHud].
 */
@Composable
fun KartHudSpeedGauge(
    telemetry: KartHudTelemetry,
    modifier: Modifier = Modifier,
) {
    val gaugeProgress =
        if (telemetry.isStarActive || telemetry.isBoosting || telemetry.isBulletActive) {
            1f
        } else {
            telemetry.driftCharge.coerceIn(0f, 1f)
        }
    val gaugeColor =
        when {
            telemetry.isBulletActive -> BOOST_FLAME
            telemetry.isStarActive -> STAR_GOLD
            telemetry.isBoosting -> BOOST_FLAME
            telemetry.driftTier >= 3 -> DRIFT_PURPLE
            telemetry.driftTier == 2 -> DRIFT_ORANGE
            telemetry.driftTier == 1 -> DRIFT_BLUE
            else -> MaterialTheme.colorScheme.primary
        }
    val statusText =
        when {
            telemetry.isBulletActive -> stringResource(R.string.hud_bullet_active)
            telemetry.isStarActive -> stringResource(R.string.hud_star_active)
            telemetry.isBoosting -> stringResource(R.string.hud_boost_active)
            telemetry.driftTier >= 3 -> stringResource(R.string.hud_ultra_drift)
            else -> stringResource(R.string.hud_drift_charge)
        }
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.race_speed_kmh, telemetry.speedKmh.coerceAtLeast(0)),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        LinearProgressIndicator(
            progress = { gaugeProgress },
            color = gaugeColor,
            modifier = Modifier.weight(1f).clearAndSetSemantics {},
        )
        Text(
            statusText,
            style = MaterialTheme.typography.labelSmall,
            color = gaugeColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
