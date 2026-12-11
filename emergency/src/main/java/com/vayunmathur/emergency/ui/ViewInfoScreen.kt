package com.vayunmathur.emergency.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.emergency.R
import com.vayunmathur.emergency.data.AllergyCriticality
import com.vayunmathur.emergency.data.EmergencyInfo
import com.vayunmathur.emergency.data.ORGAN_DONOR_NO
import com.vayunmathur.emergency.data.ORGAN_DONOR_YES
import com.vayunmathur.emergency.data.normalizeBloodType
import com.vayunmathur.emergency.data.normalizeOrganDonor
import com.vayunmathur.emergency.platform.EmergencyUiState
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.verticalShape

private val WideEmergencyMaxWidth = 1040.dp

private data class EmergencyInfoGroup(
    val title: String,
    val rows: List<Pair<String, String?>>,
)

/** The read-only info + contacts view. Adapts to two columns on expanded wide screens. */
@Composable
fun ViewInfoScreen(state: EmergencyUiState) {
    val primaryGroups = buildPrimaryGroups(state)
    val medicalGroups = buildMedicalGroups(state)
    val isEmpty = primaryGroups.isEmpty() && medicalGroups.isEmpty()

    if (!state.loading && isExpandedWidth() && primaryGroups.isNotEmpty() && medicalGroups.isNotEmpty()) {
        AppScaffold(
            topBar = {},
            isRefreshing = state.loading,
        ) { padding ->
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(padding),
                maxWidth = WideEmergencyMaxWidth,
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        for (group in primaryGroups) {
                            GroupColumn(group)
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        for (group in medicalGroups) {
                            GroupColumn(group)
                        }
                    }
                }
            }
        }
        return
    }

    LazyListScaffold(
        isRefreshing = state.loading,
    ) {
        if (state.loading) {
            // First load: empty list under the scaffold refresh indicator, no premature no-info state.
        } else if (isEmpty) {
            item {
                EmptyState(
                    title = stringResource(R.string.no_info),
                    modifier =
                        Modifier
                            .fillParentMaxSize()
                            .semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        } else {
            for (group in primaryGroups + medicalGroups) {
                groupItems(group)
            }
        }
    }
}

@Composable
private fun buildPrimaryGroups(state: EmergencyUiState): List<EmergencyInfoGroup> {
    val ownerLabel = stringResource(R.string.group_owner)
    val contactLabel = stringResource(R.string.group_emergency_contact)
    val ownerRows = ownerRows(state.info)
    val visibleContacts =
        state.info.contacts.filter {
            it.displayName.isNotBlank() || it.phoneNumber.isNotBlank()
        }
    val groups = mutableListOf<EmergencyInfoGroup>()
    if (ownerRows.isNotEmpty()) {
        groups += EmergencyInfoGroup(ownerLabel, ownerRows)
    }
    for ((contactIndex, contact) in visibleContacts.withIndex()) {
        val title =
            if (visibleContacts.size == 1) {
                contactLabel
            } else {
                "$contactLabel ${contactIndex + 1}"
            }
        val rows =
            if (contact.displayName.isBlank()) {
                listOf(contact.phoneNumber to contact.phoneType.ifBlank { null })
            } else {
                val detail =
                    if (contact.phoneType.isBlank()) {
                        contact.phoneNumber
                    } else {
                        "${contact.phoneType} · ${contact.phoneNumber}"
                    }
                listOf(contact.displayName to null, detail to null)
            }
        groups += EmergencyInfoGroup(title, rows)
    }
    return groups
}

@Composable
private fun buildMedicalGroups(state: EmergencyUiState): List<EmergencyInfoGroup> {
    val allergiesLabel = stringResource(R.string.section_allergies)
    val conditionsLabel = stringResource(R.string.section_conditions)
    val medicationsLabel = stringResource(R.string.section_current_medications)
    val allergyHigh = stringResource(R.string.allergy_high)
    val allergyLow = stringResource(R.string.allergy_low)
    val groups = mutableListOf<EmergencyInfoGroup>()
    if (state.health.allergies.isNotEmpty()) {
        groups +=
            EmergencyInfoGroup(
                allergiesLabel,
                state.health.allergies.map { allergy ->
                    val severity =
                        when (allergy.criticality) {
                            AllergyCriticality.High -> allergyHigh
                            AllergyCriticality.Low -> allergyLow
                            AllergyCriticality.Unknown -> null
                        }
                    allergy.displayName to
                        listOfNotNull(allergy.reaction, severity)
                            .joinToString(" · ")
                            .ifBlank { null }
                },
            )
    }
    if (state.health.conditions.isNotEmpty()) {
        groups +=
            EmergencyInfoGroup(
                conditionsLabel,
                state.health.conditions.map { it.displayName to null },
            )
    }
    if (state.health.medications.isNotEmpty()) {
        groups +=
            EmergencyInfoGroup(
                medicationsLabel,
                state.health.medications.map { it.displayName to null },
            )
    }
    return groups
}

/** One labelled group of segments rendered inside a single-column LazyColumn. */
private fun LazyListScope.groupItems(group: EmergencyInfoGroup) {
    item(key = "header-${group.title}") {
        CenteredCardSlot {
            GroupHeader(title = group.title)
        }
    }
    group.rows.forEachIndexed { index, (value, detail) ->
        item(key = "${group.title}-$index-$value") {
            CenteredCardSlot {
                Segment(value = value, detail = detail, index = index, count = group.rows.size)
            }
        }
    }
}

@Composable
private fun GroupColumn(group: EmergencyInfoGroup) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GroupHeader(title = group.title)
        group.rows.forEachIndexed { index, (value, detail) ->
            Segment(value = value, detail = detail, index = index, count = group.rows.size)
        }
    }
}

@Composable
private fun CenteredCardSlot(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(modifier = Modifier.widthIn(max = DesktopContentMaxWidth).fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun GroupHeader(title: String) {
    Text(
        text = title,
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(top = 16.dp, bottom = 4.dp)
                .semantics { heading() },
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * One datum as a full-width segment of its group: the value large and centered, an
 * optional detail smaller beneath it. Merged semantically so TalkBack reads value and label together.
 */
@Composable
private fun Segment(
    value: String,
    detail: String? = null,
    index: Int,
    count: Int,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 1.dp)
                .semantics(mergeDescendants = true) {},
        shape = verticalShape(index, count),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.headlineSmall,
            )
            if (detail != null) {
                Text(
                    text = detail,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Owner group rows: stored name/address when set, plus blood type and organ donor when known.
 */
@Composable
private fun ownerRows(info: EmergencyInfo): List<Pair<String, String?>> {
    val rows = mutableListOf<Pair<String, String?>>()
    if (info.name.isNotBlank()) rows += info.name to null
    val addressLabel = stringResource(R.string.field_address)
    if (info.address.isNotBlank()) rows += info.address to addressLabel
    val bloodLabel = stringResource(R.string.field_blood_type)
    val blood = normalizeBloodType(info.bloodType)
    if (blood.isNotBlank()) rows += blood to bloodLabel
    val donorLabel = stringResource(R.string.field_organ_donor)
    when (normalizeOrganDonor(info.organDonor)) {
        ORGAN_DONOR_YES -> rows += stringResource(R.string.organ_donor_yes) to donorLabel
        ORGAN_DONOR_NO -> rows += stringResource(R.string.organ_donor_no) to donorLabel
    }
    return rows
}
