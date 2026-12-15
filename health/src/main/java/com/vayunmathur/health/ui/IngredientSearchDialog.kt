package com.vayunmathur.health.ui

// SCAFFOLD SEARCH EXCEPTION: dialog-local ingredient search inside an AlertDialog; no scaffold host

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.vayunmathur.health.data.Ingredient
import com.vayunmathur.library.ui.AlertDialog
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.EmptyState
import com.vayunmathur.library.ui.HorizontalDivider
import com.vayunmathur.library.ui.IconSearch
import com.vayunmathur.library.ui.ListItem
import com.vayunmathur.library.ui.ListItemDefaults
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.platform.HealthViewModel
import kotlinx.coroutines.launch

@Composable
fun IngredientSearchDialog(
    viewModel: HealthViewModel,
    includeLocal: Boolean = false,
    onDismiss: () -> Unit,
    onIngredientSelected: (Ingredient) -> Unit
) {
    var query by rememberSaveable { mutableStateOf("") }
    var remoteResults by remember { mutableStateOf(listOf<com.vayunmathur.health.data.FoodSearchAPI.SearchResult>()) }
    var localResults by remember { mutableStateOf(listOf<Ingredient>()) }
    var isSearching by remember { mutableStateOf(false) }
    var isFetchingData by remember { mutableStateOf(false) }
    var hasSearched by rememberSaveable { mutableStateOf(false) }
    val foodDbStatus by viewModel.foodDatabaseStatus.collectAsState()
    val scope = rememberCoroutineScope()

    fun runSearch() {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || isSearching || isFetchingData) return
        isSearching = true
        scope.launch {
            val results = viewModel.searchIngredients(trimmed, includeLocal)
            remoteResults = results.remote
            localResults = results.local
            hasSearched = true
            isSearching = false
        }
    }

    LaunchedEffect(Unit) {
        if (hasSearched && query.isNotBlank() && remoteResults.isEmpty() && localResults.isEmpty()) {
            runSearch()
        }
    }

    IngredientSearchDialogContent(
        query = query,
        onQueryChange = {
            query = it
            if (it.isBlank()) hasSearched = false
        },
        includeLocal = includeLocal,
        localResults = localResults,
        remoteResults = remoteResults,
        isLoading = isSearching || isFetchingData,
        hasSearched = hasSearched,
        foodDbStatus = foodDbStatus,
        onSearch = { runSearch() },
        onRetryFoodDb = { viewModel.prepareFoodDatabase() },
        onLocalSelected = onIngredientSelected,
        onRemoteSelected = { result ->
            isFetchingData = true
            scope.launch {
                val ingredient = com.vayunmathur.health.data.FoodSearchAPI.getIngredientData(result.id, result.displayName)
                isFetchingData = false
                if (ingredient != null) {
                    onIngredientSelected(ingredient)
                }
            }
        },
        onDismiss = onDismiss,
    )
}

@Composable
internal fun IngredientSearchDialogContent(
    query: String,
    onQueryChange: (String) -> Unit,
    includeLocal: Boolean,
    localResults: List<Ingredient>,
    remoteResults: List<com.vayunmathur.health.data.FoodSearchAPI.SearchResult>,
    isLoading: Boolean,
    hasSearched: Boolean,
    foodDbStatus: com.vayunmathur.health.data.FoodDatabase.Status,
    onSearch: () -> Unit,
    onRetryFoodDb: () -> Unit,
    onLocalSelected: (Ingredient) -> Unit,
    onRemoteSelected: (com.vayunmathur.health.data.FoodSearchAPI.SearchResult) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.search_ingredient)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 600.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        label = { Text(stringResource(R.string.search)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = query.isNotBlank() && !isLoading,
                        onClick = onSearch,
                    ) {
                        Text(stringResource(R.string.search))
                    }
                }

                Spacer(Modifier.height(8.dp))

                if (isLoading) {
                    Text(stringResource(R.string.loading), modifier = Modifier.align(Alignment.CenterHorizontally))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        // Until the database is unpacked there is nothing to
                        // search but the user's own ingredients; say so here.
                        if (foodDbStatus.installed == null) {
                            item {
                                FoodDatabaseCardContent(
                                    status = foodDbStatus,
                                    onRetry = onRetryFoodDb,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }

                        // Show Local results first if included
                        if (includeLocal && localResults.isNotEmpty()) {
                            item {
                                Text(stringResource(R.string.saved_locally), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(8.dp))
                            }
                            items(localResults, key = { "local-${it.id}" }) { ingredient ->
                                ListItem(
                                    content = {
                                        Text(
                                            ingredient.displayName,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    modifier = Modifier.clickable { onLocalSelected(ingredient) }
                                )
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            }
                        }

                        // Show matches from the downloaded food database
                        if (remoteResults.isNotEmpty()) {
                            item {
                                Text(stringResource(R.string.food_database), style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(8.dp))
                            }
                            items(remoteResults, key = { "remote-${it.id}" }) { result ->
                                // Skip if already in local results to avoid duplicates
                                if (includeLocal && localResults.any { it.id == result.id.toString() }) return@items

                                ListItem(
                                    content = {
                                        Text(
                                            result.displayName,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    modifier = Modifier.clickable { onRemoteSelected(result) }
                                )
                                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            }
                        }

                        // The card above already explains an empty result set
                        // when the database isn't installed.
                        if (hasSearched && !isLoading &&
                            remoteResults.isEmpty() && localResults.isEmpty() &&
                            foodDbStatus.installed != null
                        ) {
                            item {
                                EmptyState(
                                    title = stringResource(R.string.no_results_found),
                                    icon = { IconSearch() },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }

                // ODbL requires attribution wherever this data is shown.
                Text(
                    stringResource(R.string.food_database_attribution),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    )
}
