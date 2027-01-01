package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconLock
import com.vayunmathur.library.ui.IconShield
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.IconStarBorder
import com.vayunmathur.library.ui.IconWarning
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.domain.IdentityCodec
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.IdentityRules
import com.vayunmathur.wallet.platform.IdentityDetailActions
import com.vayunmathur.wallet.platform.IdentityDetailUiState
import java.time.Instant
import java.time.ZoneOffset

/** Detail screen for one stored [com.vayunmathur.wallet.data.IdentityDocument]. */
@Composable
fun IdentityDetailScreen(
    state: IdentityDetailUiState,
    actions: IdentityDetailActions,
) {
    val doc = state.document
    val type = remember(doc?.type) { doc?.let { IdentityDocumentType.fromStorage(it.type) } }
    val fields = remember(doc?.fieldsJson) { doc?.fieldsJson?.let(IdentityCodec::decode) }
    val today = remember(state.nowMs) { Instant.ofEpochMilli(state.nowMs).atOffset(ZoneOffset.UTC).toLocalDate() }
    val expiryIso = remember(fields) { fields?.let(IdentityRules::expiryDateOf).orEmpty() }
    val expired = remember(expiryIso, today) { IdentityRules.isExpiredOnDate(expiryIso, today) }
    val sixMonthWarning =
        remember(fields, expiryIso, today) {
            fields is IdentityFields.Passport && IdentityRules.isPassportExpiringWithinSixMonths(expiryIso, today)
        }

    val typeLabel = type?.let { stringResource(IdentityTypeLabels.documentTypeRes(it)) }.orEmpty()
    val pinDesc = if (doc?.isPinned == true) stringResource(R.string.pass_unpin) else stringResource(R.string.pass_pin)
    val editDesc = stringResource(R.string.identity_edit)
    val deleteDesc = stringResource(R.string.identity_delete)
    val lockDesc = stringResource(R.string.identity_lock_now)

    DetailScaffold(
        title = doc?.title?.ifBlank { typeLabel } ?: "",
        onNavigateBack = actions.onNavigateBack,
        actions = {
            if (doc != null) {
                IconButton(
                    onClick = { actions.onTogglePin(doc) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = pinDesc },
                ) { if (doc.isPinned) IconStar() else IconStarBorder() }
                IconButton(
                    onClick = { actions.onEdit(doc) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = editDesc },
                ) { IconEdit() }
                IconButton(
                    onClick = { actions.onDelete(doc) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = deleteDesc },
                ) { IconDelete() }
                if (state.lockEnabled) {
                    IconButton(
                        onClick = actions.onLockNow,
                        modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = lockDesc },
                    ) { IconLock() }
                }
            }
        },
    ) {
        if (doc == null || fields == null) {
            Text(stringResource(R.string.identity_not_found))
        } else {
            Column(
                modifier = Modifier.alpha(if (expired) 0.65f else 1f),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                IdentityHeaderBanner(
                    typeLabel = typeLabel,
                    subtitle = doc.subtitle,
                    expired = expired,
                )
                if (sixMonthWarning) {
                    PassportValidityWarningCard()
                }
                IdentityDetailFields(fields = fields, onCopyValue = actions.onCopyValue)
                IdentityPhotoSection(
                    frontPhotoFile = actions.resolvePhotoFile(doc.frontPhotoFileName),
                    backPhotoFile = actions.resolvePhotoFile(doc.backPhotoFileName),
                )
                if (doc.notes.isNotBlank()) {
                    DetailSection(title = stringResource(R.string.pass_notes_section)) {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = doc.notes,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IdentityHeaderBanner(
    typeLabel: String,
    subtitle: String,
    expired: Boolean,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(typeLabel, style = MaterialTheme.typography.titleMedium)
            if (subtitle.isNotBlank()) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium)
            }
            if (expired) {
                Text(stringResource(R.string.pass_expired), color = MaterialTheme.colorScheme.error)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconShield()
                Text(
                    text = stringResource(R.string.identity_on_device_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PassportValidityWarningCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconWarning(tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.identity_passport_six_month_warning),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    text = stringResource(R.string.identity_passport_six_month_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
        }
    }
}
