package com.vayunmathur.recipes.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.recipes.data.ArchiveInstallInfo
import com.vayunmathur.recipes.domain.RecipeFilter
import com.vayunmathur.recipes.domain.RecipeSourceKind
import com.vayunmathur.recipes.domain.StarterRecipes
import com.vayunmathur.recipes.platform.ActiveCookTimer
import com.vayunmathur.recipes.platform.ArchiveDownloadState
import com.vayunmathur.recipes.platform.RecipeEditorDraft
import com.vayunmathur.recipes.platform.RecipesUiState
import com.vayunmathur.recipes.ui.dialogs.CustomServingsDialogContent
import com.vayunmathur.recipes.ui.dialogs.DeleteRecipeDialogContent
import com.vayunmathur.recipes.ui.dialogs.ExportFormatDialogContent
import com.vayunmathur.recipes.ui.dialogs.RatingNotesDialogContent

private const val PHONE = "spec:width=411dp,height=891dp,dpi=420"
private const val EXPANDED = "spec:width=1280dp,height=800dp,dpi=240"
private const val FIXED_INSTALLED_AT_MS = 1_798_300_000_000L

/**
 * Store listing and route-coverage previews for `:recipes`.
 * `./gradlew :recipes:metadata -PformFactor=phone` renders these into `metadata_data/photos/recipes/`.
 */
class MetadataPreviews {
    private val sampleRecipe =
        StarterRecipes.ALL.first().copy(
            isFavorite = true,
            userRating = 5,
            userNotes = "Add extra lemon zest right before serving.",
        )

    private val sampleUserRecipe =
        StarterRecipes.ALL[4].copy(
            key = "user:1",
            sourceKind = RecipeSourceKind.USER,
            rawId = 1L,
        )

    private val sampleArchiveRecipe =
        StarterRecipes.ALL[1].copy(
            key = "archive:42",
            sourceKind = RecipeSourceKind.ARCHIVE,
            rawId = 42L,
        )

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
    @Preview(name = "1-recipe-list", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview1RecipeList() {
        DynamicTheme(darkTheme = true) {
            RecipeListScreen(
                state =
                    RecipesUiState(
                        hasLoaded = true,
                        selectedFilter = RecipeFilter.ALL,
                        recipes = listOf(sampleRecipe, sampleArchiveRecipe, sampleUserRecipe),
                        archiveAvailable = true,
                        archiveRecipeCount = 500_000L,
                    ),
                actions = noopListActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "2-recipe-detail", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview2RecipeDetail() {
        DynamicTheme(darkTheme = true) {
            RecipeDetailScreen(
                recipe = sampleRecipe,
                scaleFactor = 1.0,
                actions = noopDetailActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "3-cook-mode", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview3CookMode() {
        val salmonBakeStep =
            sampleRecipe.copy(
                steps =
                    listOf(
                        "Bake for 14 minutes until the salmon flakes easily with a fork.",
                        "Rest for 2 minutes, scatter fresh dill on top, and serve warm.",
                    ),
            )
        DynamicTheme(darkTheme = true) {
            CookModeScreen(
                recipe = salmonBakeStep,
                scaleFactor = 1.0,
                activeTimers =
                    listOf(
                        ActiveCookTimer(
                            id = "t1",
                            label = "14m",
                            totalSeconds = 840L,
                            remainingSeconds = 512L,
                            isRunning = true,
                        ),
                    ),
                actions = noopCookActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "4-recipe-editor", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview4RecipeEditor() {
        DynamicTheme(darkTheme = true) {
            RecipeEditorScreen(
                draft = RecipeEditorDraft.fromRecipe(sampleRecipe).copy(recipeId = null),
                onDraftChange = {},
                onSave = {},
                onNavigateBack = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "5-archive", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview5Archive() {
        DynamicTheme(darkTheme = true) {
            ArchiveScreen(
                state =
                    ArchiveDownloadState(
                        installedInfo =
                            ArchiveInstallInfo(
                                version = "2026.12",
                                sha256 = "abc123",
                                recipeCount = 500_000L,
                                installedAtMillis = FIXED_INSTALLED_AT_MS,
                            ),
                    ),
                actions = noopArchiveActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "6-loading", device = PHONE, group = "phone", showSystemUi = true)
    @Composable
    fun Preview6Loading() {
        DynamicTheme(darkTheme = true) {
            RecipesLoadingScreen()
        }
    }

    @PreviewTest
    @Preview(name = "7-recipe-list-tablet", device = EXPANDED, group = "translate", showSystemUi = true)
    @Composable
    fun Preview7RecipeListTablet() {
        DynamicTheme(darkTheme = true) {
            RecipeListScreen(
                state =
                    RecipesUiState(
                        hasLoaded = true,
                        selectedFilter = RecipeFilter.HIGH_PROTEIN,
                        recipes = listOf(sampleRecipe, sampleUserRecipe, sampleArchiveRecipe),
                        archiveAvailable = false,
                    ),
                actions = noopListActions,
            )
        }
    }

    @PreviewTest
    @Preview(name = "8-delete-recipe-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview8DeleteDialog() {
        DynamicTheme(darkTheme = true) {
            DeleteRecipeDialogContent(
                recipeTitle = sampleRecipe.title,
                onConfirm = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "9-export-format-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview9ExportDialog() {
        DynamicTheme(darkTheme = true) {
            ExportFormatDialogContent(
                onPickFormat = {},
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "10-rating-notes-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview10RatingNotesDialog() {
        DynamicTheme(darkTheme = true) {
            RatingNotesDialogContent(
                initialRating = 4,
                initialNotes = "Great with roasted asparagus.",
                onSave = { _, _ -> },
                onDismiss = {},
            )
        }
    }

    @PreviewTest
    @Preview(name = "11-custom-servings-dialog", device = PHONE, group = "translate", showSystemUi = true)
    @Composable
    fun Preview11CustomServingsDialog() {
        DynamicTheme(darkTheme = true) {
            CustomServingsDialogContent(
                currentServings = 4.0,
                onApply = {},
                onDismiss = {},
            )
        }
    }
}
