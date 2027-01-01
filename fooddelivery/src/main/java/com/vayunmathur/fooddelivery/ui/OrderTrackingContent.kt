package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.fooddelivery.R
import com.vayunmathur.fooddelivery.data.FoodOrderRecord
import com.vayunmathur.fooddelivery.data.OrderStage
import com.vayunmathur.fooddelivery.data.SavedAddress
import com.vayunmathur.fooddelivery.data.parseIsoMillis
import com.vayunmathur.fooddelivery.domain.ExternalUrls
import com.vayunmathur.fooddelivery.domain.MoneyFormat
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberIs24Hour
import com.vayunmathur.library.util.sharedText
import kotlin.time.Instant

private const val MILLIS_PER_MINUTE = 60_000L

/** Stateless live order-tracking layout for [OrderTrackingScreen] and screenshot previews. */
@Composable
internal fun OrderTrackingContent(
    order: FoodOrderRecord?,
    loading: Boolean,
    sessionId: String,
    destination: SavedAddress? = null,
    onBack: () -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    nowMs: Long? = null,
) {
    val sideBySide = isExpandedWidth() || isCompactHeight()
    AppScaffold(
        title = {
            Text(
                order?.displayTitle ?: stringResource(R.string.tracking),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("food-order-merchant-$sessionId"),
            )
        },
        onNavigateBack = onBack,
        isRefreshing = loading,
        refreshEnabled = false,
    ) { padding ->
        val o = order
        when {
            loading && o == null -> Box(Modifier.fillMaxSize().padding(padding))
            o == null ->
                EmptyState(
                    title = stringResource(R.string.order_not_found),
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            sideBySide ->
                Row(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                    TrackingMap(destination = destination, modifier = Modifier.weight(1f).fillMaxHeight())
                    Surface(
                        modifier = Modifier.width(380.dp).fillMaxHeight(),
                        tonalElevation = 3.dp,
                        shadowElevation = 8.dp,
                    ) {
                        TrackingDetailsColumn(
                            order = o,
                            bottomPadding = padding.calculateBottomPadding(),
                            onOpenUrl = onOpenUrl,
                            nowMs = nowMs,
                        )
                    }
                }
            else ->
                Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                    TrackingMap(destination = destination, modifier = Modifier.fillMaxSize())
                    Surface(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                        tonalElevation = 3.dp,
                        shadowElevation = 12.dp,
                    ) {
                        TrackingDetailsColumn(
                            order = o,
                            bottomPadding = padding.calculateBottomPadding(),
                            onOpenUrl = onOpenUrl,
                            nowMs = nowMs,
                        )
                    }
                }
        }
    }
}

@Composable
private fun TrackingDetailsColumn(
    order: FoodOrderRecord,
    bottomPadding: Dp,
    onOpenUrl: (String) -> Unit,
    nowMs: Long? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .padding(bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        StageHeader(order = order, nowMs = nowMs)
        if (order.items.isNotEmpty() || order.totalCents > 0L) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    order.items.forEach { item ->
                        Text(
                            "${item.quantity}x ${item.title}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (order.totalCents > 0L) {
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                stringResource(R.string.total),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                MoneyFormat.formatCents(order.totalCents),
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        }
        val trackingUrl = order.trackingUrl?.let(ExternalUrls::httpsUrl)
        if (trackingUrl != null) {
            Button(
                onClick = { onOpenUrl(trackingUrl) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.open_live_tracking))
            }
        }
        val continueUrl = order.continueUrl.takeIf { order.isPendingCheckout }?.let(ExternalUrls::httpsUrl)
        if (continueUrl != null) {
            OutlinedButton(
                onClick = { onOpenUrl(continueUrl) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.continue_checkout))
            }
        }
    }
}

@Composable
private fun StageHeader(
    order: FoodOrderRecord,
    nowMs: Long? = null,
) {
    val stage = order.stage
    val locale = LocalConfiguration.current.locales[0]
    val is24 = rememberIs24Hour()
    Column(modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(
            stage.label,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        val rawEta = order.eta?.trim().orEmpty()
        if (!order.isTerminal && rawEta.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            val isoMs = parseIsoMillis(rawEta)
            val etaLine =
                if (isoMs != null) {
                    val minutes = ((isoMs - (nowMs ?: System.currentTimeMillis())) / MILLIS_PER_MINUTE).toInt()
                    if (minutes > 0) {
                        stringResource(
                            R.string.eta_minutes,
                            minutes,
                            DateString.time(Instant.fromEpochMilliseconds(isoMs), is24Hour = is24, locale = locale),
                        )
                    } else {
                        stringResource(R.string.eta_any_moment)
                    }
                } else {
                    stringResource(R.string.eta_label, rawEta)
                }
            Text(
                text = etaLine,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { stageProgress(stage) },
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
        )
    }
}

private fun stageProgress(stage: OrderStage): Float =
    when (stage) {
        OrderStage.CHECKOUT_PENDING -> 0.1f
        OrderStage.CONFIRMED -> 0.25f
        OrderStage.PREPARING -> 0.45f
        OrderStage.READY -> 0.65f
        OrderStage.OUT_FOR_DELIVERY -> 0.8f
        OrderStage.ARRIVING -> 0.92f
        OrderStage.DELIVERED, OrderStage.PICKED_UP, OrderStage.CANCELLED -> 1f
    }
