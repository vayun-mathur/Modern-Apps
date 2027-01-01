package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.IconCar
import com.vayunmathur.library.ui.IconFlight
import com.vayunmathur.library.ui.IconHealth
import com.vayunmathur.library.ui.IconPerson
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.IconVerify
import com.vayunmathur.library.ui.IconWork
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.IdentityDocument
import com.vayunmathur.wallet.domain.IdentityCodec
import com.vayunmathur.wallet.domain.IdentityDocumentType
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.IdentityRules
import java.time.Instant
import java.time.ZoneOffset

/** One stored identity document card: always masks sensitive numbers in list preview and shows validity badges. */
@Composable
fun IdentityCard(
    document: IdentityDocument,
    isSelected: Boolean,
    nowMs: Long,
    onClick: () -> Unit,
) {
    val type = remember(document.type) { IdentityDocumentType.fromStorage(document.type) }
    val fields = remember(document.fieldsJson) { IdentityCodec.decode(document.fieldsJson) }
    val today = remember(nowMs) { Instant.ofEpochMilli(nowMs).atOffset(ZoneOffset.UTC).toLocalDate() }
    val expiryIso = remember(fields) { fields?.let(IdentityRules::expiryDateOf).orEmpty() }
    val expired = remember(expiryIso, today) { IdentityRules.isExpiredOnDate(expiryIso, today) }
    val passportSixMonthWarning =
        remember(fields, expiryIso, today) {
            fields is IdentityFields.Passport && IdentityRules.isPassportExpiringWithinSixMonths(expiryIso, today)
        }
    val maskedNumber = remember(fields) { fields?.let(IdentityRules::primaryMaskedNumber).orEmpty() }
    val typeLabel = stringResource(IdentityTypeLabels.documentTypeRes(type))
    val headline = document.title.ifBlank { typeLabel }
    val cardColors =
        if (isSelected) {
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            CardDefaults.cardColors()
        }

    Card(
        onClick = onClick,
        colors = cardColors,
        modifier =
            Modifier
                .alpha(if (expired) 0.55f else 1f)
                .semantics { selected = isSelected },
    ) {
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            leadingContent = { IdentityTypeIcon(type) },
            headlineContent = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (document.isPinned) IconStar(Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(headline)
                }
            },
            supportingContent = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    val sub = listOf(typeLabel, document.subtitle).filter { it.isNotBlank() }.joinToString(" · ")
                    Text(sub)
                    if (maskedNumber.isNotBlank()) {
                        Text(maskedNumber, style = MaterialTheme.typography.bodySmall)
                    }
                    if (expired) {
                        StatusBadgePill(
                            text = stringResource(R.string.pass_expired),
                            container = MaterialTheme.colorScheme.errorContainer,
                            content = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    } else if (passportSixMonthWarning) {
                        StatusBadgePill(
                            text = stringResource(R.string.identity_passport_six_month_warning),
                            container = MaterialTheme.colorScheme.tertiaryContainer,
                            content = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun IdentityTypeIcon(type: IdentityDocumentType) {
    when (type) {
        IdentityDocumentType.PASSPORT,
        IdentityDocumentType.VISA_RESIDENCE,
        IdentityDocumentType.TRUSTED_TRAVELER,
        -> IconFlight()
        IdentityDocumentType.HEALTH_INSURANCE -> IconHealth()
        IdentityDocumentType.VEHICLE_INSURANCE_REG -> IconCar()
        IdentityDocumentType.ORG_ID -> IconWork()
        IdentityDocumentType.TAX_SOCIAL_ID -> IconVerify()
        IdentityDocumentType.DRIVERS_LICENSE,
        IdentityDocumentType.NATIONAL_ID,
        -> IconPerson()
    }
}

@Composable
private fun StatusBadgePill(
    text: String,
    container: Color,
    content: Color,
) {
    Surface(
        color = container,
        contentColor = content,
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.padding(top = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
