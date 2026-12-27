package com.vayunmathur.recipes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Snackbar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.RecipeFilter
import com.vayunmathur.recipes.domain.StarterRecipes
import com.vayunmathur.recipes.platform.ActiveCookTimer
import com.vayunmathur.recipes.platform.ArchiveDownloadState
import com.vayunmathur.recipes.platform.RecipeEditorDraft
import com.vayunmathur.recipes.platform.RecipesUiState

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val TALL_PHONE = "spec:width=411dp,height=1600dp,dpi=420"

/**
 * Non-store screenshot captures (`group = "translate"`) covering every remaining UI state,
 * error banner, plural, and messenger notification so `StringScreenshotCoverage` has exact
 * red-box bounds for every translatable string in `:recipes`.
 */
class TranslatePreviews {
    private val noopListActions =
        RecipeListActions(
            onQueryChange = {},
            onFilterSelect = {},
            onRecipeClick = {},
            onToggleFavorite = {},
            onCreateRecipe = {},
            onImportRecipe = {},
            onOpenArchive = {},
        )

    private val noopDetailActions =
        RecipeDetailActions(
            onNavigateBack = {},
            onSelectScaleFactor = {},
            onOpenCustomServings = {},
            onStartCookMode = {},
            onLogToHealth = {},
            onAddToGroceries = {},
            onToggleFavorite = {},
            onOpenRatingNotes = {},
            onOpenExport = {},
            onEdit = {},
            onDelete = { _, _ -> },
        )

    private val noopCookActions =
        CookModeActions(
            onNavigateBack = {},
            onStartTimer = { _, _ -> },
            onToggleTimer = {},
            onResetTimer = {},
            onDismissTimer = {},
        )

    private val noopArchiveActions =
        ArchiveScreenActions(
            onNavigateBack = {},
            onCheckManifest = {},
            onDownload = {},
            onCancelDownload = {},
            onRemoveArchive = {},
        )

    @PreviewTest
    @Preview(name = "90-recipe-list-empty", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview90EmptyList() {
        DynamicTheme(darkTheme = true) {
            RecipeListScreen(
                state =
                    RecipesUiState(
                        hasLoaded = true,
                        query = "truffle",
                        selectedFilter = RecipeFilter.VEGETARIAN,
                        recipes = emptyList(),
                        archiveAvailable = false,
                    ),
                actions = noopListActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "91-recipe-detail-tall", device = TALL_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview91DetailAllSections() {
        val full =
            StarterRecipes.ALL.first().copy(
                isFavorite = true,
                userRating = 5,
                userNotes = "Great weeknight dinner with roasted broccoli.",
            )
        DynamicTheme(darkTheme = true) {
            RecipeDetailScreen(
                recipe = full,
                scaleFactor = 1.0,
                actions = noopDetailActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "92-recipe-detail-missing", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview92DetailMissing() {
        DynamicTheme(darkTheme = true) {
            RecipeDetailScreen(
                recipe = null,
                scaleFactor = 1.0,
                actions = noopDetailActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "93-cook-mode-final-step", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview93CookModeFinal() {
        val oneStep =
            StarterRecipes.ALL.first().copy(
                steps = listOf("Rest for 2 minutes, scatter fresh dill on top, and serve warm."),
            )
        DynamicTheme(darkTheme = true) {
            CookModeScreen(
                recipe = oneStep,
                scaleFactor = 1.0,
                activeTimers =
                    listOf(
                        ActiveCookTimer(
                            id = "done1",
                            label = "2m",
                            totalSeconds = 120L,
                            remainingSeconds = 0L,
                            isRunning = false,
                        ),
                    ),
                actions = noopCookActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "94-recipe-editor-edit-tall", device = TALL_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview94EditorEditAllFields() {
        DynamicTheme(darkTheme = true) {
            RecipeEditorScreen(
                draft = RecipeEditorDraft.fromRecipe(StarterRecipes.ALL.first()).copy(recipeId = 7L),
                onDraftChange = {},
                onSave = {},
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "95-archive-downloading", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview95ArchiveDownloading() {
        DynamicTheme(darkTheme = true) {
            ArchiveScreen(
                state =
                    ArchiveDownloadState(
                        isDownloading = true,
                        downloadedBytes = 42L * 1024L * 1024L,
                        totalBytes = 180L * 1024L * 1024L,
                        statusMessage = stringResource(R.string.archive_downloading),
                        errorMessage = stringResource(R.string.error_archive_network),
                    ),
                actions = noopArchiveActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "96-archive-manifest-error", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview96ArchiveManifestError() {
        DynamicTheme(darkTheme = true) {
            ArchiveScreen(
                state =
                    ArchiveDownloadState(
                        statusMessage = stringResource(R.string.archive_manifest_ready, "2026.12"),
                        errorMessage = stringResource(R.string.error_archive_download_failed),
                    ),
                actions = noopArchiveActions,
            )
        }
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
    @PreviewTest
    @Preview(name = "97-messenger-statuses", device = TALL_PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview97MessengerStatuses() {
        DynamicTheme(darkTheme = true) {
            AppScaffold(title = stringResource(R.string.cook_mode_title)) { padding ->
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = true,
                            onClick = {},
                            label = { Text(stringResource(R.string.filter_quick)) },
                        )
                        FilterChip(
                            selected = true,
                            onClick = {},
                            label = { Text(stringResource(R.string.filter_high_protein)) },
                        )
                        FilterChip(
                            selected = true,
                            onClick = {},
                            label = { Text(stringResource(R.string.filter_vegetarian)) },
                        )
                        FilterChip(
                            selected = false,
                            onClick = {},
                            label = { Text(stringResource(R.string.cook_hide_ingredients)) },
                        )
                    }
                    Snackbar { Text(stringResource(R.string.status_recipe_saved)) }
                    Snackbar { Text(stringResource(R.string.status_recipe_deleted)) }
                    Snackbar { Text(stringResource(R.string.status_notes_saved)) }
                    Snackbar { Text(stringResource(R.string.status_export_complete)) }
                    Snackbar { Text(stringResource(R.string.archive_installed_status)) }
                    Snackbar { Text(stringResource(R.string.archive_removed_status)) }
                    Snackbar { Text(stringResource(R.string.cook_timer_done_message, "14m")) }
                    Snackbar { Text(pluralStringResource(R.plurals.status_imported_recipes, 1, 1)) }
                    Snackbar { Text(pluralStringResource(R.plurals.status_imported_recipes, 5, 5)) }
                    Snackbar { Text(stringResource(R.string.error_health_not_installed)) }
                    Snackbar { Text(stringResource(R.string.error_share_unavailable)) }
                    Snackbar { Text(stringResource(R.string.error_picker_unavailable)) }
                    Snackbar { Text(stringResource(R.string.error_import_no_recipes)) }
                    Snackbar { Text(stringResource(R.string.error_import_failed)) }
                    Snackbar { Text(stringResource(R.string.error_export_failed)) }
                }
            }
        }
    }
}
