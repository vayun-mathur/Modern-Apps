package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.data.ConditionEntry
import com.vayunmathur.health.data.LabResultEntry
import com.vayunmathur.health.data.MedicationEntry
import com.vayunmathur.health.data.MedicationStatus
import com.vayunmathur.health.ui.components.HealthRow
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconCheck
import com.vayunmathur.library.ui.IconMedication
import com.vayunmathur.library.ui.IconMonitorHeart
import com.vayunmathur.library.ui.IconScience
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Surface
import com.vayunmathur.library.ui.SwipeActionsBox
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.animatedColor
import com.vayunmathur.library.ui.animatedDp

/**
 * The Medical tab's lower sections: conditions, lab results and medications.
 *
 * Internal section bodies for [MedicalPage], kept in a separate file so each stays under the
 * `ui`-package file-length limit. The expandable-group kit lives in MedicalCategoryGroup.kt.
 */
@Composable
internal fun MedicalSwipeDeleteRow(
    entryId: String,
    isPendingDelete: Boolean,
    deleteLabel: String,
    onDelete: () -> Unit,
    content: @Composable () -> Unit,
) {
    key(entryId, isPendingDelete) {
        SwipeActionsBox(
            enableStartToEnd = false,
            onEndToStart = onDelete,
            accessibilityActions = listOf(
                CustomAccessibilityAction(deleteLabel) { onDelete(); true },
            ),
            content = content,
        )
    }
}

@Composable
internal fun MedicalConditionsSection(
    entries: List<ConditionEntry>,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (ConditionEntry) -> Unit,
    pendingDeleteId: String? = null,
) {
    MedicalCategoryGroup(
        title = stringResource(R.string.conditions),
        icon = { modifier, tint -> IconMonitorHeart(modifier, tint) },
        isExpanded = isExpanded,
        onToggle = onToggle,
        itemCount = entries.size,
    ) { index ->
        val entry = entries[index]
        MedicalSwipeDeleteRow(
            entryId = entry.id,
            isPendingDelete = pendingDeleteId == entry.id,
            deleteLabel = stringResource(R.string.a11y_delete_condition),
            onDelete = { onDelete(entry) },
        ) {
            HealthRow(
                headline = entry.displayName,
                leadingIcon = { modifier, tint -> IconMonitorHeart(modifier, tint) },
                leadingTint = HealthColors.Medical,
                trailing = { Text(medicalDateString(entry.onsetAt)) },
                onClick = { onEdit(entry.id) },
            )
        }
    }
}

@Composable
internal fun MedicalLabSection(
    entries: List<LabResultEntry>,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (LabResultEntry) -> Unit,
    pendingDeleteId: String? = null,
) {
    MedicalCategoryGroup(
        title = stringResource(R.string.lab_results),
        icon = { modifier, tint -> IconScience(modifier, tint) },
        isExpanded = isExpanded,
        onToggle = onToggle,
        itemCount = entries.size,
    ) { index ->
        val entry = entries[index]
        MedicalSwipeDeleteRow(
            entryId = entry.id,
            isPendingDelete = pendingDeleteId == entry.id,
            deleteLabel = stringResource(R.string.a11y_delete_lab_result),
            onDelete = { onDelete(entry) },
        ) {
            HealthRow(
                headline = entry.displayName,
                leadingIcon = { modifier, tint -> IconScience(modifier, tint) },
                leadingTint = HealthColors.Medical,
                trailing = { Text(medicalDateString(entry.takenAt)) },
                onClick = { onEdit(entry.id) },
            )
        }
    }
}

/**
 * Medications as a category: what is being taken now above a nested past-medications row.
 *
 * Current rows carry the one-tap take-dose button in place of the date; finished courses sit
 * behind the nested row and show their start date like every other category.
 */
@Composable
internal fun MedicalMedicationsSection(
    entries: List<MedicationEntry>,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    pastExpanded: Boolean,
    onTogglePast: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (MedicationEntry) -> Unit,
    onTakeDose: (String) -> Unit,
    pendingDeleteId: String? = null,
) {
    val current = entries.filter { it.status == MedicationStatus.Active }
    val past = entries.filter { it.status != MedicationStatus.Active }
    MedicalCategoryGroup(
        title = stringResource(R.string.nav_medication),
        icon = { modifier, tint -> IconMedication(modifier, tint) },
        isExpanded = isExpanded,
        onToggle = onToggle,
        itemCount = current.size + if (past.isNotEmpty()) 1 else 0,
    ) { index ->
        if (index < current.size) {
            val entry = current[index]
            MedicalSwipeDeleteRow(
                entryId = entry.id,
                isPendingDelete = pendingDeleteId == entry.id,
                deleteLabel = stringResource(R.string.a11y_delete_medication),
                onDelete = { onDelete(entry) },
            ) {
                HealthRow(
                    headline = listOfNotNull(
                        entry.displayName,
                        entry.strength,
                    ).joinToString(" "),
                    leadingIcon = { modifier, tint -> IconMedication(modifier, tint) },
                    leadingTint = HealthColors.Medical,
                    trailing = {
                        val takeDoseLabel = stringResource(R.string.a11y_record_dose_taken, entry.displayName)
                        // One tap to log a dose without opening anything, which is the
                        // only way this gets used for a medication with no reminder set.
                        IconButton(
                            onClick = { onTakeDose(entry.id) },
                            modifier = Modifier.semantics { contentDescription = takeDoseLabel },
                        ) {
                            IconCheck(tint = HealthColors.Medical)
                        }
                    },
                    onClick = { onEdit(entry.id) },
                )
            }
        } else {
            val nestedAttached = pastExpanded
            val nestedColor = animatedColor(
                if (nestedAttached) {
                    MaterialTheme.colorScheme.secondaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                }
            )
            val nestedBottom = animatedDp(if (nestedAttached) 4.dp else 16.dp)
            val pastStateLabel = stringResource(
                if (nestedAttached) R.string.a11y_expanded else R.string.a11y_collapsed,
            )
            Column {
                Surface(
                    onClick = onTogglePast,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .semantics {
                            heading()
                            stateDescription = pastStateLabel
                        },
                    shape = RoundedCornerShape(
                        topStart = 4.dp,
                        topEnd = 4.dp,
                        bottomStart = nestedBottom,
                        bottomEnd = nestedBottom,
                    ),
                    color = nestedColor,
                ) {
                    HealthRow(
                        headline = stringResource(R.string.past_medications),
                        leadingIcon = { modifier, tint ->
                            IconMedication(modifier, tint)
                        },
                        leadingTint = HealthColors.Medical,
                    )
                }
                ExpandVisibility(visible = nestedAttached) {
                    Column {
                        Spacer(Modifier.height(2.dp))
                        past.forEachIndexed { pastIndex, entry ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = medicalGroupShape(
                                    pastIndex,
                                    past.size,
                                    flatTop = pastIndex == 0,
                                ),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ) {
                                MedicalSwipeDeleteRow(
                                    entryId = entry.id,
                                    isPendingDelete = pendingDeleteId == entry.id,
                                    deleteLabel = stringResource(R.string.a11y_delete_medication),
                                    onDelete = { onDelete(entry) },
                                ) {
                                    HealthRow(
                                        headline = listOfNotNull(
                                            entry.displayName,
                                            entry.strength,
                                        ).joinToString(" "),
                                        leadingIcon = { modifier, tint ->
                                            IconMedication(modifier, tint)
                                        },
                                        leadingTint = HealthColors.Medical,
                                        trailing = {
                                            Text(medicalDateString(entry.startedAt))
                                        },
                                        onClick = { onEdit(entry.id) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal const val CATEGORY_CONDITIONS = "conditions"
internal const val CATEGORY_LABS = "labs"
internal const val CATEGORY_MEDICATIONS = "medications"
