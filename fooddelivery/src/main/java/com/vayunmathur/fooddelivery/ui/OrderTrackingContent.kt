package com.vayunmathur.fooddelivery.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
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
import com.vayunmathur.fooddelivery.data.Order
import com.vayunmathur.fooddelivery.data.OrderStage
import com.vayunmathur.library.image.compose.AsyncImage
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.rememberIs24Hour
import com.vayunmathur.library.util.sharedText
import java.util.Locale
import kotlin.time.Instant

/** Stateless tracking layout for previews; [OrderTrackingScreen] owns polling. */
@Composable
internal fun OrderTrackingContent(
    order: Order?,
    loading: Boolean,
    orderId: Int,
    onBack: () -> Unit = {},
    onCallCourier: (String) -> Unit = {},
    onOpenUrl: (String) -> Unit = {},
    nowMs: Long? = null,
) {
    val sideBySide = isExpandedWidth() || isCompactHeight()
    AppScaffold(
        // Title slot rather than the string overload so the merchant name can carry the shared
        // key it travels in on from the Orders row.
        title = {
            Text(
                order?.merchant?.name ?: stringResource(R.string.tracking),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.sharedText("food-order-merchant-$orderId"),
            )
        },
        onNavigateBack = onBack,
        isRefreshing = loading,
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
                Row(
                    Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
                ) {
                    TrackingMap(o, Modifier.weight(1f).fillMaxHeight())
                    Surface(
                        modifier = Modifier.width(380.dp).fillMaxHeight(),
                        tonalElevation = 3.dp,
                        shadowElevation = 8.dp,
                    ) {
                        TrackingDetailsColumn(
                            order = o,
                            bottomPadding = padding.calculateBottomPadding(),
                            onCallCourier = onCallCourier,
                            onOpenUrl = onOpenUrl,
                            nowMs = nowMs,
                        )
                    }
                }

            else ->
                Box(
                    Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
                ) {
                    // Map runs edge to edge; the details float on top of it.
                    TrackingMap(o, Modifier.fillMaxSize())
                    Surface(
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                        tonalElevation = 3.dp,
                        shadowElevation = 12.dp,
                    ) {
                        TrackingDetailsColumn(
                            order = o,
                            bottomPadding = padding.calculateBottomPadding(),
                            onCallCourier = onCallCourier,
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
    order: Order,
    bottomPadding: Dp,
    onCallCourier: (String) -> Unit,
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
        StageHeader(order, nowMs = nowMs)
        CourierCard(order, onCall = onCallCourier)
        order.deliveryTrackingUrl?.takeIf { it.isNotBlank() }?.let { url ->
            Button(
                onClick = { onOpenUrl(url) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.live_courier_map)) }
        }
        order.proofOfDeliveryImageUrl?.takeIf { it.isNotBlank() }?.let { url ->
            Text(
                stringResource(R.string.delivered_photo),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            AsyncImage(
                model = url,
                contentDescription = stringResource(R.string.delivered_photo),
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(RoundedCornerShape(12.dp)),
            )
        }
    }
}

@Composable
private fun StageHeader(
    order: Order,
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

        val eta = order.etaMillis
        if (stage != OrderStage.DELIVERED && eta != null) {
            val minutes = ((eta - (nowMs ?: System.currentTimeMillis())) / 60_000L).toInt()
            Spacer(Modifier.height(4.dp))
            Text(
                if (minutes > 0) {
                    stringResource(
                        R.string.eta_minutes,
                        minutes,
                        DateString.time(Instant.fromEpochMilliseconds(eta), is24Hour = is24, locale = locale),
                    )
                } else {
                    stringResource(R.string.eta_any_moment)
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        order.driverDistanceMiles?.let { miles ->
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.driver_distance, "%.1f".format(Locale.US, miles)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = {
                when (stage) {
                    OrderStage.PREPARING_SOON -> 0.1f
                    OrderStage.PREPARING -> 0.3f
                    OrderStage.READY -> 0.5f
                    OrderStage.PICKED_UP -> if (order.isDelivery) 0.65f else 1f
                    OrderStage.DRIVING -> 0.8f
                    OrderStage.ARRIVING -> 0.95f
                    OrderStage.DELIVERED -> 1f
                }
            },
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
        )
    }
}

@Composable
private fun CourierCard(
    order: Order,
    onCall: (String) -> Unit,
) {
    val name = order.courierName?.takeIf { it.isNotBlank() } ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val image = order.courierImageUrl?.takeIf { it.isNotBlank() }
                if (image != null) {
                    AsyncImage(
                        model = image,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(44.dp).clip(CircleShape),
                    )
                } else {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        shape = CircleShape,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) { IconPerson() }
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.your_courier),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                order.courierPhone?.takeIf { it.isNotBlank() }?.let { phone ->
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(onClick = { onCall(phone) }) {
                        Text(stringResource(R.string.call))
                    }
                }
            }
        }
    }
}
