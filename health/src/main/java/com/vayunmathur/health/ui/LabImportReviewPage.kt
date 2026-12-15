package com.vayunmathur.health.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.domain.LabExtraction
import com.vayunmathur.health.platform.MedicalViewModel
import com.vayunmathur.health.platform.cancelLabImport
import com.vayunmathur.health.platform.confirmLabImport
import com.vayunmathur.health.platform.removeExtractedResult
import com.vayunmathur.library.ui.DetailScaffold
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FormSection
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.util.NavBackStack

/**
 * Confirmation gate for PDF lab import: extracted rows are shown (new
 * catalogue tests marked) and only [confirmLabImport] writes anything.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabImportReviewPage(backStack: NavBackStack<Route>, viewModel: MedicalViewModel) {
    val state by viewModel.labImportState.collectAsState()
    androidx.activity.compose.BackHandler { viewModel.cancelLabImport(); backStack.pop() }
    LabImportReviewContent(
        state = state,
        onBack = { viewModel.cancelLabImport(); backStack.pop() },
        onConfirm = { viewModel.confirmLabImport(); backStack.pop() },
        onRemove = { index -> viewModel.removeExtractedResult(index) },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LabImportReviewContent(
    state: MedicalViewModel.LabImportState,
    onBack: () -> Unit,
    onConfirm: () -> Unit,
    onRemove: (Int) -> Unit,
) {
    DetailScaffold(
        title = stringResource(R.string.lab_import_review_title),
        onNavigateBack = onBack,
        actions = {
            TextButton(
                enabled = state.results.isNotEmpty(),
                onClick = onConfirm,
            ) { Text(stringResource(R.string.lab_import_confirm)) }
        },
    ) {
        FormSection(title = state.displayName) {
            state.failures.forEach { failure ->
                Text(
                    failure,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (state.results.isEmpty()) {
                Text(
                    stringResource(R.string.no_matches),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.results.forEachIndexed { index, result ->
                if (index > 0) HorizontalDivider()
                val isNew = LabExtraction.normalizeName(result.name) !in state.matchedNames
                val headline = listOfNotNull(
                    result.name,
                    result.value?.toString() ?: result.valueText,
                    result.unit,
                ).joinToString(" · ")
                val details = listOfNotNull(
                    result.date?.toString(),
                    stringResource(R.string.lab_import_from_pdf, result.page),
                    result.panel,
                ).joinToString(" · ")
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            headline,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (details.isNotEmpty()) {
                            Text(
                                details,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isNew) {
                            Text(
                                stringResource(R.string.lab_import_new_test),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    TextButton(onClick = { onRemove(index) }) {
                        Text(stringResource(R.string.lab_import_remove))
                    }
                }
            }
        }
    }
}
