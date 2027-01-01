package com.vayunmathur.globalesim.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.domain.ActiveNetworkInfo
import com.vayunmathur.globalesim.domain.DataRemainingEstimate
import com.vayunmathur.globalesim.domain.DataRemainingEstimator
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.network.RateDto
import com.vayunmathur.globalesim.platform.toCountryRate
import com.vayunmathur.library.ui.AssistChip
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.IconSignalFull
import com.vayunmathur.library.ui.IconSignalNone
import com.vayunmathur.library.ui.IconSim
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import kotlin.math.roundToInt

private const val PERCENT_SCALE = 100
private val HEADER_ICON_SIZE = 18.dp
private val CHIP_ICON_SIZE = 18.dp
private val GAUGE_HEIGHT = 8.dp
private val GAUGE_CORNER_RADIUS = 4.dp
private val MIN_TOUCH_TARGET = 48.dp

/**
 * Live remaining-data tracker card on the Purchase screen: combines the user's
 * wallet balance with the on-device detected cellular network (or country
 * locale fallback) and rate catalog to display an estimated remaining data
 * headline, determinate progress gauge, and live network/rate subtitle.
 */
@Composable
fun DataRemainingCard(
    walletBalanceCents: Long,
    rates: List<RateDto>,
    activeNetwork: ActiveNetworkInfo,
    modifier: Modifier = Modifier,
    onRequestSimPermission: (() -> Unit)? = null,
) {
    val countryRates = remember(rates) { rates.map(RateDto::toCountryRate) }
    val estimate =
        remember(walletBalanceCents, countryRates, activeNetwork) {
            DataRemainingEstimator.estimate(
                walletBalanceCents = walletBalanceCents,
                rates = countryRates,
                activeNetwork = activeNetwork,
            )
        }
    val headline = estimateHeadline(estimate)
    val subtitle = estimateSubtitle(estimate)
    val hasLiveCellular =
        estimate is DataRemainingEstimate.ExactCarrier ||
            (estimate is DataRemainingEstimate.CountryRange && !estimate.isFromLocaleFallback)
    val showSimPermissionChip =
        activeNetwork.isMultiSim &&
            !activeNetwork.hasPhoneStatePermission &&
            onRequestSimPermission != null

    Card(modifier.fillMaxWidth()) {
        Column(
            modifier =
                Modifier
                    .padding(16.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DataRemainingHeader(hasLiveCellular = hasLiveCellular)
            Text(
                text = headline,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (estimate !is DataRemainingEstimate.Unavailable) {
                DataRemainingGauge(estimate = estimate, headline = headline)
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (showSimPermissionChip) {
                AssistChip(
                    onClick = onRequestSimPermission,
                    label = {
                        Text(
                            text = stringResource(R.string.data_remaining_allow_sim_access),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        IconSim(modifier = Modifier.size(CHIP_ICON_SIZE).clearAndSetSemantics {})
                    },
                    modifier = Modifier.defaultMinSize(minHeight = MIN_TOUCH_TARGET),
                )
            }
        }
    }
}

@Composable
private fun DataRemainingHeader(hasLiveCellular: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (hasLiveCellular) {
            IconSignalFull(
                modifier = Modifier.size(HEADER_ICON_SIZE).clearAndSetSemantics {},
                tint = MaterialTheme.colorScheme.primary,
            )
        } else {
            IconSignalNone(
                modifier = Modifier.size(HEADER_ICON_SIZE).clearAndSetSemantics {},
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(R.string.data_remaining_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
private fun DataRemainingGauge(
    estimate: DataRemainingEstimate,
    headline: String,
) {
    val percent = (estimate.progressFraction * PERCENT_SCALE).roundToInt().coerceIn(0, PERCENT_SCALE)
    val gaugeDesc =
        stringResource(
            R.string.data_remaining_gauge_description,
            headline,
            percent,
            QuoteMath.formatCents(estimate.scaleCents),
        )
    val indicatorColor =
        when {
            estimate.walletBalanceCents == 0L -> MaterialTheme.colorScheme.error
            estimate is DataRemainingEstimate.CountryRange && estimate.isFromLocaleFallback ->
                MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.primary
        }
    LinearProgressIndicator(
        progress = { estimate.progressFraction },
        color = indicatorColor,
        modifier =
            Modifier
                .fillMaxWidth()
                .height(GAUGE_HEIGHT)
                .clip(RoundedCornerShape(GAUGE_CORNER_RADIUS))
                .semantics { contentDescription = gaugeDesc },
    )
}

@Composable
private fun estimateHeadline(estimate: DataRemainingEstimate): String =
    when (estimate) {
        is DataRemainingEstimate.ExactCarrier -> {
            val formatted = DataRemainingEstimator.formatDataAmount(estimate.remainingGb)
            if (estimate.walletBalanceCents == 0L) {
                stringResource(R.string.data_remaining_exact, formatted)
            } else {
                stringResource(R.string.data_remaining_approx, formatted)
            }
        }
        is DataRemainingEstimate.CountryRange -> {
            val formatted = DataRemainingEstimator.formatDataRange(estimate.minRemainingGb, estimate.maxRemainingGb)
            if (estimate.walletBalanceCents == 0L) {
                stringResource(R.string.data_remaining_exact, formatted)
            } else {
                stringResource(R.string.data_remaining_approx, formatted)
            }
        }
        is DataRemainingEstimate.Unavailable -> stringResource(R.string.data_remaining_unavailable)
    }

@Composable
private fun estimateSubtitle(estimate: DataRemainingEstimate): String =
    when (estimate) {
        is DataRemainingEstimate.ExactCarrier ->
            stringResource(
                R.string.data_remaining_on_carrier,
                estimate.carrierName,
                estimate.countryCode,
                QuoteMath.formatCents(estimate.ratePerGbUsdCents),
            )
        is DataRemainingEstimate.CountryRange ->
            when {
                estimate.isFromLocaleFallback ->
                    stringResource(
                        R.string.data_remaining_locale_fallback,
                        estimate.countryName,
                        QuoteMath.formatCents(estimate.cheapestRatePerGbUsdCents),
                    )
                estimate.cheapestRatePerGbUsdCents == estimate.highestRatePerGbUsdCents ->
                    stringResource(
                        R.string.data_remaining_in_country_single,
                        estimate.countryName,
                        QuoteMath.formatCents(estimate.cheapestRatePerGbUsdCents),
                    )
                else ->
                    stringResource(
                        R.string.data_remaining_in_country_range,
                        estimate.countryName,
                        QuoteMath.formatCents(estimate.cheapestRatePerGbUsdCents),
                        QuoteMath.formatCents(estimate.highestRatePerGbUsdCents),
                    )
            }
        is DataRemainingEstimate.Unavailable ->
            if (estimate.hasRates) {
                stringResource(R.string.data_remaining_no_network_hint)
            } else {
                stringResource(R.string.data_remaining_no_rates_hint)
            }
    }
