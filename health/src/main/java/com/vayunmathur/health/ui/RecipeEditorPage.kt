@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.vayunmathur.health.ui

// DIALOG LOCAL EXCEPTION: ingredient search -> quantity is a chained two-step flow that passes a non-serializable Ingredient and ServingUnit between steps and mutates the editor-local draft list (identity-matched on confirm); there is no route/result shape for Ingredient yet, so the quantity step cannot be a route without a ViewModel draft stash

import kotlin.uuid.Uuid
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.vayunmathur.health.data.Ingredient
import com.vayunmathur.health.data.ServingUnit
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconAdd
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconDelete
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.health.R
import com.vayunmathur.health.Route
import com.vayunmathur.health.platform.HealthViewModel
import com.vayunmathur.library.util.NavBackStack
import com.vayunmathur.library.ui.R as UiR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipeEditorPage(backStack: NavBackStack<Route>, viewModel: HealthViewModel, recipeId: String? = null) {
    // Saveable so process death restores an in-progress name instead of losing the draft.
    var recipeName by rememberSaveable(recipeId) { mutableStateOf("") }
    var recipeIngredients by remember { mutableStateOf(listOf<RecipeIngredientData>()) }
    var showSearch by rememberSaveable(recipeId) { mutableStateOf(false) }
    var editingIngredientData by remember { mutableStateOf<RecipeIngredientData?>(null) }
    var isAddingNewIngredient by rememberSaveable(recipeId) { mutableStateOf(false) }
    // Guards against repeated taps launching multiple saves (which created
    // duplicate recipes and popped the back stack more than once).
    var saving by remember { mutableStateOf(false) }

    // Load existing recipe if editing
    LaunchedEffect(recipeId) {
        if (recipeId != null) {
            val loaded = viewModel.loadRecipeForEdit(recipeId)
            if (loaded != null) {
                // Don't clobber a name restored by rememberSaveable after process death.
                if (recipeName.isBlank()) recipeName = loaded.name
                recipeIngredients = loaded.ingredients.map { RecipeIngredientData(it.ingredient, it.unit, it.quantity) }
            }
        }
    }

    if (showSearch) {
        IngredientSearchDialog(
            viewModel = viewModel,
            includeLocal = true,
            onDismiss = { showSearch = false },
            onIngredientSelected = { ingredient ->
                showSearch = false
                // Default to 100g
                editingIngredientData = RecipeIngredientData(
                    ingredient,
                    ServingUnit(id = Uuid.random().toString(), ingredientId = ingredient.id, name = "g", grams = 1.0),
                    100.0
                )
                isAddingNewIngredient = true
            }
        )
    }

    val currentEditing = editingIngredientData
    if (currentEditing != null) {
        IngredientQuantityDialog(
            viewModel = viewModel,
            ingredient = currentEditing.ingredient,
            initialQuantity = currentEditing.quantity,
            initialUnit = currentEditing.unit,
            onDismiss = {
                editingIngredientData = null
                isAddingNewIngredient = false
            },
            onConfirm = { quantity, unit ->
                if (isAddingNewIngredient) {
                    recipeIngredients = recipeIngredients +
                        RecipeIngredientData(currentEditing.ingredient, unit, quantity)
                } else {
                    recipeIngredients = recipeIngredients.map {
                        if (it === currentEditing) {
                            RecipeIngredientData(it.ingredient, unit, quantity)
                        } else {
                            it
                        }
                    }
                }
                editingIngredientData = null
                isAddingNewIngredient = false
            },
        )
    }

    AppScaffold(
        title = if (recipeId == null) stringResource(R.string.create_recipe) else stringResource(R.string.edit_recipe),
        backStack = backStack,
    ) { padding ->
        RecipeEditorContent(
            recipeName = recipeName,
            onRecipeNameChange = { recipeName = it },
            recipeIngredients = recipeIngredients,
            saveEnabled = recipeName.isNotBlank() && recipeIngredients.isNotEmpty() && !saving,
            onAddIngredient = { showSearch = true },
            onEditIngredient = { riData ->
                editingIngredientData = riData
                isAddingNewIngredient = false
            },
            onDeleteIngredient = { riData -> recipeIngredients = recipeIngredients - riData },
            onSave = {
                if (!saving) {
                    saving = true
                    val items = recipeIngredients.map {
                        HealthViewModel.RecipeIngredientLoad(it.ingredient, it.unit, it.quantity)
                    }
                    viewModel.saveRecipe(recipeId, recipeName.trim(), items) {
                        backStack.pop()
                    }
                }
            },
            modifier = Modifier.padding(padding),
        )
    }
}

/** Stateless recipe editor: name field, ingredient list and save action. */
@Composable
internal fun RecipeEditorContent(
    recipeName: String,
    onRecipeNameChange: (String) -> Unit,
    recipeIngredients: List<RecipeIngredientData>,
    saveEnabled: Boolean,
    onAddIngredient: () -> Unit,
    onEditIngredient: (RecipeIngredientData) -> Unit,
    onDeleteIngredient: (RecipeIngredientData) -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DesktopMaxWidthContainer(modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp).fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        OutlinedTextField(
            value = recipeName,
            onValueChange = onRecipeNameChange,
            label = { Text(stringResource(R.string.recipe_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.ingredients), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = onAddIngredient) {
                IconAdd()
                Spacer(Modifier.width(4.dp))
                Text(stringResource(UiR.string.add))
            }
        }
        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(recipeIngredients, key = { index, item -> "${item.ingredient.id}:$index" }) { _, riData ->
                Card(modifier = Modifier.fillMaxWidth().clickable { onEditIngredient(riData) }) {
                    Row(modifier = Modifier.padding(8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                riData.ingredient.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("${riData.quantity} ${riData.unit.name}", style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { onDeleteIngredient(riData) }) {
                            IconDelete()
                        }
                    }
                }
            }
        }
        Button(onClick = onSave, modifier = Modifier.fillMaxWidth(), enabled = saveEnabled) {
            Text(stringResource(R.string.save_recipe))
        }
        }
    }
}

/** Immutable value describing recipe ingredient data. */
data class RecipeIngredientData(
    val ingredient: Ingredient,
    val unit: ServingUnit,
    val quantity: Double
)
