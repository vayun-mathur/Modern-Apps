package com.vayunmathur.auto.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.auto.R
import com.vayunmathur.auto.platform.DiscoveredApp
import com.vayunmathur.auto.protocol.NavSnapshot
import com.vayunmathur.library.carhost.HostTemplate
import com.vayunmathur.library.ui.IconMap
import com.vayunmathur.library.ui.IconNavigationArrow
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text

/** State snapshot for the Coolwalk dashboard's primary navigation card. */
@Immutable
data class CarDashboardNavState(
    val navApp: DiscoveredApp?,
    val template: HostTemplate? = null,
    val snapshot: NavSnapshot? = null,
)

/**
 * Primary left Coolwalk dashboard card: hosts the live navigation map surface
 * and floats the active turn-by-turn guidance card above it, or renders a
 * clean fallback card when no navigation car app is installed.
 */
@Composable
fun CarDashboardNavCard(
    state: CarDashboardNavState,
    onOpenNav: () -> Unit,
    modifier: Modifier = Modifier,
    mapContent: @Composable (Modifier) -> Unit = { CarMapSurfaceIsland(it, forwardTouches = false) },
) {
    val palette = LocalCarPalette.current
    val navApp = state.navApp
    if (navApp == null) {
        Surface(
            modifier = modifier.fillMaxSize(),
            shape = CarCardShape,
            color = palette.cardSurface,
        ) {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                IconMap(
                    modifier = Modifier.size(48.dp),
                    tint = palette.accent,
                )
                Text(
                    text = stringResource(R.string.car_nav_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = palette.primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.car_nav_no_app),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.secondaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }
    val guidance = extractGuidanceOverlay(state.template, state.snapshot)
    Surface(
        onClick = onOpenNav,
        modifier = modifier.fillMaxSize(),
        shape = CarCardShape,
        color = palette.cardSurface,
    ) {
        Box(Modifier.fillMaxSize()) {
            mapContent(Modifier.fillMaxSize())
            if (guidance != null) {
                GuidanceOverlayCard(
                    guidance = guidance,
                    modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
                )
            }
            NavAppBadgePill(
                app = navApp,
                etaText = guidance?.etaText,
                modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
            )
        }
    }
}

@Immutable
private data class GuidanceOverlay(
    val distanceText: String?,
    val cue: String?,
    val road: String?,
    val lanesText: String?,
    val etaText: String?,
)

private fun extractGuidanceOverlay(
    template: HostTemplate?,
    snapshot: NavSnapshot?,
): GuidanceOverlay? {
    when (template) {
        is HostTemplate.Navigation -> {
            if (template.navigating || !template.cue.isNullOrBlank() || !template.road.isNullOrBlank()) {
                return GuidanceOverlay(
                    distanceText = template.distanceText,
                    cue = template.cue,
                    road = template.road,
                    lanesText = template.lanesText,
                    etaText = template.etaText,
                )
            }
        }
        is HostTemplate.LegacyNav -> {
            val s = template.state
            if (s.navigating || !s.cue.isNullOrBlank() || !s.road.isNullOrBlank()) {
                return GuidanceOverlay(
                    distanceText = s.distanceText,
                    cue = s.cue,
                    road = s.road,
                    lanesText = s.lanesText,
                    etaText = s.etaText,
                )
            }
        }
        else -> Unit
    }
    if (snapshot?.guidanceActive == true) {
        val distance = snapshot.nextTurnDistanceM?.let { formatMeters(it) }
        val cue = snapshot.maneuver?.takeIf { it.isNotBlank() }
        val road = snapshot.nextRoad?.takeIf { it.isNotBlank() }
        if (cue != null || road != null || distance != null) {
            return GuidanceOverlay(
                distanceText = distance,
                cue = cue,
                road = road,
                lanesText = null,
                etaText = null,
            )
        }
    }
    return null
}

private fun formatMeters(meters: Int): String =
    if (meters >= METERS_PER_KM) {
        val tenths = (meters / HUNDRED_METERS)
        "${tenths / TENTHS_DIVISOR}.${tenths % TENTHS_DIVISOR} km"
    } else {
        "$meters m"
    }

@Composable
private fun GuidanceOverlayCard(
    guidance: GuidanceOverlay,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    val headline = guidance.cue ?: guidance.road ?: stringResource(R.string.car_nav_guiding)
    Surface(
        modifier = modifier.fillMaxWidth(0.92f),
        shape = RoundedCornerShape(18.dp),
        color = palette.navGuidanceSurface,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconNavigationArrow(
                modifier = Modifier.size(30.dp),
                tint = palette.onNavGuidance,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                guidance.distanceText?.let { dist ->
                    Text(
                        text = dist,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.onNavGuidance,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.onNavGuidance,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                guidance.road?.takeIf { it != headline }?.let { road ->
                    Text(
                        text = road,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.onNavGuidance.copy(alpha = 0.88f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                guidance.lanesText?.let { lanes ->
                    Text(
                        text = lanes,
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.onNavGuidance,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun NavAppBadgePill(
    app: DiscoveredApp,
    etaText: String?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalCarPalette.current
    val label = app.label.toString()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = palette.cardSurfaceElevated.copy(alpha = 0.92f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CarAppIcon(
                icon = app.icon,
                label = label,
                contentDescription = null,
                size = 24.dp,
            )
            Text(
                text = etaText ?: label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val METERS_PER_KM = 1_000
private const val HUNDRED_METERS = 100
private const val TENTHS_DIVISOR = 10
