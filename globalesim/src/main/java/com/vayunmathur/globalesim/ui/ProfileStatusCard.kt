package com.vayunmathur.globalesim.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.globalesim.R
import com.vayunmathur.globalesim.domain.QuoteMath
import com.vayunmathur.globalesim.network.ProfileDto
import com.vayunmathur.globalesim.platform.EsimUiState
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text

/**
 * Primary status card for the Purchase tab: shows setup terms before the
 * first payment, provisioning status while an eSIM is being created, or
 * live balance and pending-credit status once the eSIM exists.
 */
@Composable
fun ProfileStatusCard(
    state: EsimUiState,
    modifier: Modifier = Modifier,
) {
    val profile = state.profile
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            when {
                profile == null && state.pendingCreditCents > 0 -> {
                    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                        Text(
                            stringResource(R.string.payment_received),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.semantics { heading() },
                        )
                        Text(
                            stringResource(R.string.creating_esim),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
                profile == null -> SetupTerms()
                else -> BalanceSummary(profile, state.balanceStale, state.pendingCreditCents)
            }
        }
    }
}

/** Setup terms for a phone with no eSIM yet. The $3 fee gets its own line. */
@Composable
private fun SetupTerms() {
    Text(
        stringResource(R.string.setup_headline),
        style = MaterialTheme.typography.titleMedium,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { heading() },
    )
    Text(
        stringResource(R.string.setup_subtitle),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 4.dp),
    )
    Text(
        stringResource(R.string.setup_fee_title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 12.dp),
    )
    Text(
        stringResource(R.string.setup_fee_detail),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(top = 2.dp),
    )
}

@Composable
private fun BalanceSummary(
    profile: ProfileDto,
    stale: Boolean,
    pendingCreditCents: Long,
) {
    // A stale read with no history is a placeholder zero, not a real balance.
    val unknown = stale && profile.status == "unknown" && profile.walletUsdCents == 0L
    val unavailableDesc = stringResource(R.string.balance_unavailable)
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(
            if (unknown) "—" else QuoteMath.formatCents(profile.walletUsdCents),
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier.semantics {
                    heading()
                    if (unknown) contentDescription = unavailableDesc
                },
        )
        Text(
            if (stale && !unknown) {
                stringResource(R.string.balance_with_status_last_known, statusLabel(profile.status))
            } else {
                stringResource(R.string.balance_with_status, statusLabel(profile.status))
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (pendingCreditCents > 0) {
            Text(
                stringResource(R.string.pending_credit_on_its_way, QuoteMath.formatCents(pendingCreditCents)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun statusLabel(status: String): String =
    when (status) {
        "pending" -> stringResource(R.string.status_activating)
        "active" -> stringResource(R.string.status_active)
        "suspended" -> stringResource(R.string.status_paused)
        "terminated" -> stringResource(R.string.status_terminated)
        "unknown" -> stringResource(R.string.status_checking)
        else -> status.replaceFirstChar { it.uppercase() }
    }
