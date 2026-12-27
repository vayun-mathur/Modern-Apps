package com.vayunmathur.recipes.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilterChip
import com.vayunmathur.library.ui.FloatingActionButton
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDownload
import com.vayunmathur.library.ui.IconMenuBook
import com.vayunmathur.library.ui.IconUpload
import com.vayunmathur.library.ui.LazyListScaffold
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.ScaffoldSearch
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.RecipeFilter
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.platform.RecipesUiState
import com.vayunmathur.recipes.ui.components.RecipeCard
import java.text.NumberFormat
import java.util.Locale

/** Callbacks surfaced by [RecipeListScreen]. */
data class RecipeListActions(
    val onQueryChange: (String) -> Unit,
    val onFilterSelect: (RecipeFilter) -> Unit,
    val onRecipeClick: (RecipeItem) -> Unit,
    val onToggleFavorite: (String) -> Unit,
    val onCreateRecipe: () -> Unit,
    val onImportRecipe: () -> Unit,
    val onOpenArchive: () -> Unit,
)

/**
 * Primary browse and search screen for MA Recipes: scaffold-hosted title/ingredient search,
 * quick filter chips, offline archive banner, and adaptive phone/tablet recipe cards.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipeListScreen(
    state: RecipesUiState,
    actions: RecipeListActions,
) {
    val expanded = isExpandedWidth()
    LazyListScaffold(
        search =
            ScaffoldSearch(
                query = state.query,
                onQueryChange = actions.onQueryChange,
                placeholder = stringResource(R.string.search_hint),
            ),
        actions = {
            IconButton(onClick = actions.onImportRecipe) {
                IconUpload()
            }
            IconButton(onClick = actions.onOpenArchive) {
                IconDownload()
            }
        },
        floatingActionButton = {
            FloatingActionButton(onClick = actions.onCreateRecipe) {
                IconAdd()
            }
        },
        horizontalPadding = 16.dp,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        isRefreshing = state.isSearching,
        refreshEnabled = false,
    ) {
        item(key = "filters") {
            FilterChipsRow(
                selected = state.selectedFilter,
                onSelect = actions.onFilterSelect,
            )
        }
        item(key = "archive-banner") {
            ArchiveStatusBanner(
                archiveAvailable = state.archiveAvailable,
                archiveRecipeCount = state.archiveRecipeCount,
                onManage = actions.onOpenArchive,
            )
        }

        if (state.recipes.isEmpty() && state.hasLoaded && !state.isSearching) {
            item(key = "empty") {
                EmptyState(
                    icon = { IconMenuBook() },
                    title = stringResource(R.string.empty_recipes_title),
                    message = stringResource(R.string.empty_recipes_message),
                )
            }
        } else if (expanded) {
            val rows = state.recipes.chunked(2)
            items(rows, key = { pair -> pair.joinToString("|") { it.key } }) { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    pair.forEach { recipe ->
                        RecipeCard(
                            recipe = recipe,
                            onClick = { actions.onRecipeClick(recipe) },
                            onToggleFavorite = { actions.onToggleFavorite(recipe.key) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) {
                        androidx.compose.foundation.layout
                            .Spacer(Modifier.weight(1f))
                    }
                }
            }
        } else {
            items(state.recipes, key = { it.key }) { recipe ->
                RecipeCard(
                    recipe = recipe,
                    onClick = { actions.onRecipeClick(recipe) },
                    onToggleFavorite = { actions.onToggleFavorite(recipe.key) },
                )
            }
        }
    }
}

@Composable
private fun FilterChipsRow(
    selected: RecipeFilter,
    onSelect: (RecipeFilter) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RecipeFilter.entries.forEach { filter ->
            FilterChip(
                selected = selected == filter,
                onClick = { onSelect(filter) },
                label = { Text(stringResource(filterLabelRes(filter))) },
            )
        }
    }
}

@Composable
private fun ArchiveStatusBanner(
    archiveAvailable: Boolean,
    archiveRecipeCount: Long,
    onManage: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
            ),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.archive_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                val subtitle =
                    if (archiveAvailable && archiveRecipeCount > 0L) {
                        val formatted = NumberFormat.getIntegerInstance(Locale.US).format(archiveRecipeCount)
                        stringResource(R.string.archive_banner_installed, formatted)
                    } else {
                        stringResource(R.string.archive_banner_starter_hint)
                    }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onManage) {
                Text(stringResource(R.string.archive_open_action))
            }
        }
    }
}

private fun filterLabelRes(filter: RecipeFilter): Int =
    when (filter) {
        RecipeFilter.ALL -> R.string.filter_all
        RecipeFilter.FAVORITES -> R.string.filter_favorites
        RecipeFilter.MY_RECIPES -> R.string.filter_my_recipes
        RecipeFilter.QUICK -> R.string.filter_quick
        RecipeFilter.HIGH_PROTEIN -> R.string.filter_high_protein
        RecipeFilter.VEGETARIAN -> R.string.filter_vegetarian
    }
