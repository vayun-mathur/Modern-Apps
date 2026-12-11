package com.vayunmathur.globalesim.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.network.RateDto
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedColor
import com.vayunmathur.library.ui.animatedDp

private val MIN_TOUCH_TARGET = 48.dp

/**
 * Expandable country rate card showing the country name, lowest per-GB price,
 * and (when expanded) the per-carrier breakdown or fallback rate line.
 */
@Composable
fun CountryRateCard(
    rate: RateDto,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val collapsedColor = MaterialTheme.colorScheme.surfaceVariant
    val expandedColor = MaterialTheme.colorScheme.secondaryContainer
    val headerColor = animatedColor(if (isExpanded) expandedColor else collapsedColor)
    val bottomRadius = animatedDp(if (isExpanded) 4.dp else 16.dp)
    val stateLabel =
        stringResource(if (isExpanded) R.string.pricing_expanded else R.string.pricing_collapsed)
    val clickActionLabel =
        stringResource(if (isExpanded) R.string.pricing_collapse_carriers else R.string.pricing_expand_carriers)

    Column(modifier) {
        Surface(
            onClick = onToggle,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = MIN_TOUCH_TARGET)
                    .semantics {
                        stateDescription = stateLabel
                        onClick(label = clickActionLabel) {
                            onToggle()
                            true
                        }
                    },
            shape =
                RoundedCornerShape(
                    topStart = 16.dp,
                    topEnd = 16.dp,
                    bottomStart = bottomRadius,
                    bottomEnd = bottomRadius,
                ),
            color = headerColor,
        ) {
            ListItem(
                content = {
                    Text(
                        text = rate.countryName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                supportingContent = {
                    Text(
                        stringResource(
                            R.string.price_from_per_gb,
                            QuoteMath.formatCents(rate.pricePerGbUsdCents),
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        ExpandVisibility(visible = isExpanded) {
            Column {
                Spacer(Modifier.height(2.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        if (rate.networks.isEmpty()) {
                            ListItem(
                                modifier = Modifier.semantics(mergeDescendants = true) {},
                                content = {
                                    Text(
                                        stringResource(
                                            R.string.carrier_breakdown_unavailable,
                                            QuoteMath.formatCents(rate.pricePerGbUsdCents),
                                        ),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            )
                        } else {
                            rate.networks.forEach { net ->
                                ListItem(
                                    modifier = Modifier.semantics(mergeDescendants = true) {},
                                    content = {
                                        Text(
                                            net.operator,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    supportingContent = {
                                        Text(
                                            stringResource(
                                                R.string.price_per_gb,
                                                QuoteMath.formatCents(net.pricePerGbUsdCents),
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
