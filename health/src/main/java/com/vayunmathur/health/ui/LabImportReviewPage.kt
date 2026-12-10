package com.vayunmathur.health.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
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
    DetailScaffold(
        title = stringResource(R.string.lab_import_review_title),
        onNavigateBack = { viewModel.cancelLabImport(); backStack.pop() },
        actions = {
            TextButton(
                enabled = state.results.isNotEmpty(),
                onClick = { viewModel.confirmLabImport(); backStack.pop() },
            ) { Text(stringResource(R.string.lab_import_confirm)) }
        },
    ) {
        FormSection(title = state.displayName) {
            state.failures.forEach { Text(it) }
            if (state.results.isEmpty()) {
                Text(stringResource(R.string.no_matches))
            }
            state.results.forEachIndexed { index, result ->
                val isNew = LabExtraction.normalizeName(result.name) !in state.matchedNames
                Text(
                    listOfNotNull(
                        result.name,
                        result.value?.toString() ?: result.valueText,
                        result.unit,
                        result.date?.toString(),
                        stringResource(R.string.lab_import_from_pdf, result.page),
                        if (isNew) stringResource(R.string.lab_import_new_test) else null,
                        result.panel,
                    ).joinToString(" · "),
                )
                TextButton(onClick = { viewModel.removeExtractedResult(index) }) {
                    Text(stringResource(R.string.lab_import_remove))
                }
            }
        }
    }
}
