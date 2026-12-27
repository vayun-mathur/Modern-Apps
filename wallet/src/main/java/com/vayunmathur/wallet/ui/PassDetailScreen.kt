package com.vayunmathur.wallet.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconContrast
import com.vayunmathur.library.ui.IconCopy
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.IconEdit
import com.vayunmathur.library.ui.IconMoreVert
import com.vayunmathur.library.ui.IconNote
import com.vayunmathur.library.ui.IconShare
import com.vayunmathur.library.ui.IconStar
import com.vayunmathur.library.ui.IconStarBorder
import com.vayunmathur.library.ui.IconSunny
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.OverflowMenu
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.BcbpBoardingPass
import com.vayunmathur.wallet.domain.BcbpParser
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.PassSource
import com.vayunmathur.wallet.domain.isExpired
import com.vayunmathur.wallet.platform.PassDetailActions
import com.vayunmathur.wallet.platform.PassDetailUiState
import com.vayunmathur.wallet.platform.applyMaxScreenBrightness
import com.vayunmathur.wallet.platform.findActivity
import com.vayunmathur.wallet.platform.restoreScreenBrightness
import java.time.Instant
import java.time.ZoneOffset

/** Backward-compatible overload for direct detail callers and tests. */
@Composable
fun PassDetailScreen(
    pass: Pass?,
    decodeFields: (String) -> List<PassField>,
    onNavigateBack: () -> Unit,
    onShare: (Pass) -> Unit,
    onDelete: (Pass) -> Unit,
    nowMs: Long = System.currentTimeMillis(),
) {
    PassDetailScreen(
        state = PassDetailUiState(pass = pass, nowMs = nowMs),
        actions =
            PassDetailActions(
                decodeFields = decodeFields,
                onNavigateBack = onNavigateBack,
                onShare = onShare,
                onDelete = onDelete,
            ),
    )
}

/** One pass or loyalty card: auto-brightness, tap-to-zoom barcode, BCBP hero, live flight status, and notes. */
@Composable
fun PassDetailScreen(
    state: PassDetailUiState,
    actions: PassDetailActions,
) {
    val pass = state.pass
    val context = LocalContext.current
    val hasBarcode = !pass?.barcodeMessage.isNullOrBlank()

    DisposableEffect(state.autoMaxBrightness, hasBarcode) {
        val activity = if (state.autoMaxBrightness && hasBarcode) context.findActivity() else null
        val previous = activity?.applyMaxScreenBrightness()
        onDispose {
            if (activity != null && previous != null) activity.restoreScreenBrightness(previous)
        }
    }

    val referenceDate =
        remember(state.nowMs) { Instant.ofEpochMilli(state.nowMs).atOffset(ZoneOffset.UTC).toLocalDate() }
    val bcbp =
        remember(pass?.barcodeMessage, referenceDate) {
            pass?.barcodeMessage?.takeIf { it.isNotBlank() }?.let { BcbpParser.parse(it, referenceDate) }
        }
    var selectedLegIndex by rememberSaveable(pass?.id) { mutableIntStateOf(0) }

    val shareDesc = stringResource(R.string.pass_share)
    val deleteDesc = stringResource(R.string.pass_delete)
    val pinDesc = if (pass?.isPinned == true) stringResource(R.string.pass_unpin) else stringResource(R.string.pass_pin)

    DetailScaffold(
        title = pass?.logoText?.ifBlank { pass.description }?.ifBlank { pass.organizationName } ?: "",
        onNavigateBack = actions.onNavigateBack,
        isRefreshing = state.flightRefresh.isRefreshing,
        onRefresh =
            if (pass != null && bcbp != null) {
                { actions.onRefreshFlightStatus(pass, selectedLegIndex) }
            } else {
                null
            },
        refreshEnabled = pass != null && bcbp != null,
        actions = {
            if (pass != null) {
                IconButton(
                    onClick = { actions.onTogglePin(pass) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = pinDesc },
                ) { if (pass.isPinned) IconStar() else IconStarBorder() }
                IconButton(
                    onClick = { actions.onShare(pass) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = shareDesc },
                ) { IconShare() }
                IconButton(
                    onClick = { actions.onDelete(pass) },
                    modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = deleteDesc },
                ) { IconDelete() }
                PassDetailOverflowMenu(pass = pass, state = state, actions = actions)
            }
        },
    ) {
        if (pass == null) {
            Text(stringResource(R.string.pass_not_found))
        } else {
            PassDetailBody(
                pass = pass,
                state = state,
                actions = actions,
                bcbp = bcbp,
                selectedLegIndex = selectedLegIndex,
                onSelectLeg = { selectedLegIndex = it },
            )
        }
    }
}

@Composable
private fun PassDetailOverflowMenu(
    pass: Pass,
    state: PassDetailUiState,
    actions: PassDetailActions,
) {
    OverflowMenu(icon = { IconMoreVert() }) {
        if (pass.source == PassSource.LOYALTY_CARD.name) {
            Item(
                text = stringResource(R.string.pass_edit_card),
                leadingIcon = { IconEdit() },
                onClick = { actions.onEditLoyaltyCard(pass) },
            )
        }
        Item(
            text =
                if (pass.notes.isBlank()) {
                    stringResource(
                        R.string.pass_notes_add,
                    )
                } else {
                    stringResource(R.string.pass_notes_edit)
                },
            leadingIcon = { IconNote() },
            onClick = { actions.onEditNotes(pass) },
        )
        Item(
            text = stringResource(R.string.pass_duplicate),
            leadingIcon = { IconCopy() },
            onClick = { actions.onDuplicate(pass) },
        )
        Item(
            text =
                if (state.autoMaxBrightness) {
                    stringResource(R.string.pass_brightness_on)
                } else {
                    stringResource(R.string.pass_brightness_off)
                },
            leadingIcon = { if (state.autoMaxBrightness) IconSunny() else IconContrast() },
            onClick = { actions.onToggleAutoBrightness(!state.autoMaxBrightness) },
        )
    }
}

@Composable
private fun PassDetailBody(
    pass: Pass,
    state: PassDetailUiState,
    actions: PassDetailActions,
    bcbp: BcbpBoardingPass?,
    selectedLegIndex: Int,
    onSelectLeg: (Int) -> Unit,
) {
    val expired = isExpired(pass.expirationDate, state.nowMs)
    val front =
        remember(pass.id, pass.primaryFieldsJson, pass.secondaryFieldsJson, pass.auxiliaryFieldsJson) {
            actions.decodeFields(pass.primaryFieldsJson) +
                actions.decodeFields(pass.secondaryFieldsJson) +
                actions.decodeFields(pass.auxiliaryFieldsJson)
        }
    val back = remember(pass.id, pass.backFieldsJson) { actions.decodeFields(pass.backFieldsJson) }

    Column(
        modifier = Modifier.alpha(if (expired) 0.6f else 1f),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (bcbp != null) {
            BoardingPassHero(
                boardingPass = bcbp,
                selectedLegIndex = selectedLegIndex,
                catalog = state.catalog,
                onSelectLeg = onSelectLeg,
                onCopyValue = actions.onCopyValue,
            )
            LiveFlightStatusCard(
                status = state.cachedFlightStatus,
                refreshState = state.flightRefresh,
                catalog = state.catalog,
                onRefresh = { actions.onRefreshFlightStatus(pass, selectedLegIndex) },
            )
        }
        PassSummaryCard(pass = pass, expired = expired, actions = actions)
        PassNotesSection(pass = pass, onEditNotes = { actions.onEditNotes(pass) })
        if (front.isNotEmpty()) {
            PassFieldsSection(
                title = stringResource(R.string.pass_details),
                fields = front,
                onCopy = actions.onCopyValue,
            )
        }
        if (back.isNotEmpty()) {
            PassFieldsSection(
                title = stringResource(R.string.pass_back_fields),
                fields = back,
                onCopy = actions.onCopyValue,
            )
        }
    }
}

@Composable
private fun PassNotesSection(
    pass: Pass,
    onEditNotes: () -> Unit,
) {
    DetailSection(title = stringResource(R.string.pass_notes_section)) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (pass.notes.isNotBlank()) Text(pass.notes, style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(onClick = onEditNotes) {
                    Text(
                        if (pass.notes.isBlank()) {
                            stringResource(
                                R.string.pass_notes_add,
                            )
                        } else {
                            stringResource(R.string.pass_notes_edit)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PassFieldsSection(
    title: String,
    fields: List<PassField>,
    onCopy: (String, String) -> Unit,
) {
    DetailSection(title = title) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                fields.forEach { field ->
                    val label = field.label.ifBlank { field.key }
                    val copyDesc = stringResource(R.string.pass_copy_field, label)
                    ListItem(
                        headlineContent = { Text(field.value) },
                        supportingContent = if (field.label.isNotBlank()) ({ Text(field.label) }) else null,
                        trailingContent =
                            if (field.value.isNotBlank()) {
                                {
                                    IconButton(
                                        onClick = { onCopy(label, field.value) },
                                        modifier =
                                            Modifier.semantics(mergeDescendants = true) {
                                                contentDescription =
                                                    copyDesc
                                            },
                                    ) { IconCopy(Modifier.size(18.dp)) }
                                }
                            } else {
                                null
                            },
                    )
                }
            }
        }
    }
}
