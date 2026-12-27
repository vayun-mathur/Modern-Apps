package com.vayunmathur.recipes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.IconButton
import com.vayunmathur.library.ui.IconSave
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedTextField
import com.vayunmathur.library.ui.Text
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.platform.RecipeEditorDraft

/** Form screen for creating or editing a custom user recipe stored in Room 3. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecipeEditorScreen(
    draft: RecipeEditorDraft,
    onDraftChange: (RecipeEditorDraft) -> Unit,
    onSave: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    val isEditing = draft.recipeId != null
    AppScaffold(
        title = stringResource(if (isEditing) R.string.editor_edit_title else R.string.editor_new_title),
        onNavigateBack = onNavigateBack,
        actions = {
            IconButton(onClick = onSave, enabled = draft.isValid) {
                IconSave()
            }
        },
    ) { padding ->
        DesktopMaxWidthContainer(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = draft.title,
                    onValueChange = { onDraftChange(draft.copy(title = it)) },
                    label = { Text(stringResource(R.string.field_title)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.description,
                    onValueChange = { onDraftChange(draft.copy(description = it)) },
                    label = { Text(stringResource(R.string.field_description)) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = draft.cuisine,
                        onValueChange = { onDraftChange(draft.copy(cuisine = it)) },
                        label = { Text(stringResource(R.string.field_cuisine)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = draft.category,
                        onValueChange = { onDraftChange(draft.copy(category = it)) },
                        label = { Text(stringResource(R.string.field_category)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = draft.tagsText,
                    onValueChange = { onDraftChange(draft.copy(tagsText = it)) },
                    label = { Text(stringResource(R.string.field_tags)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    NumericField(
                        value = draft.prepMinutesText,
                        onValueChange = { onDraftChange(draft.copy(prepMinutesText = it)) },
                        label = stringResource(R.string.field_prep_minutes),
                        modifier = Modifier.weight(1f),
                    )
                    NumericField(
                        value = draft.cookMinutesText,
                        onValueChange = { onDraftChange(draft.copy(cookMinutesText = it)) },
                        label = stringResource(R.string.field_cook_minutes),
                        modifier = Modifier.weight(1f),
                    )
                    NumericField(
                        value = draft.servingsText,
                        onValueChange = { onDraftChange(draft.copy(servingsText = it)) },
                        label = stringResource(R.string.field_servings),
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = draft.ingredientsText,
                    onValueChange = { onDraftChange(draft.copy(ingredientsText = it)) },
                    label = { Text(stringResource(R.string.field_ingredients)) },
                    minLines = 4,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = draft.stepsText,
                    onValueChange = { onDraftChange(draft.copy(stepsText = it)) },
                    label = { Text(stringResource(R.string.field_steps)) },
                    minLines = 4,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    text = stringResource(R.string.section_nutrition),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                NutritionFieldsSection(draft, onDraftChange)

                Button(
                    onClick = onSave,
                    enabled = draft.isValid,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            }
        }
    }
}

@Composable
private fun NutritionFieldsSection(
    draft: RecipeEditorDraft,
    onDraftChange: (RecipeEditorDraft) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NumericField(
                value = draft.caloriesText,
                onValueChange = { onDraftChange(draft.copy(caloriesText = it)) },
                label = stringResource(R.string.field_calories),
                modifier = Modifier.weight(1f),
            )
            NumericField(
                value = draft.proteinText,
                onValueChange = { onDraftChange(draft.copy(proteinText = it)) },
                label = stringResource(R.string.field_protein),
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NumericField(
                value = draft.carbsText,
                onValueChange = { onDraftChange(draft.copy(carbsText = it)) },
                label = stringResource(R.string.field_carbs),
                modifier = Modifier.weight(1f),
            )
            NumericField(
                value = draft.fatText,
                onValueChange = { onDraftChange(draft.copy(fatText = it)) },
                label = stringResource(R.string.field_fat),
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NumericField(
                value = draft.fiberText,
                onValueChange = { onDraftChange(draft.copy(fiberText = it)) },
                label = stringResource(R.string.field_fiber),
                modifier = Modifier.weight(1f),
            )
            NumericField(
                value = draft.sugarText,
                onValueChange = { onDraftChange(draft.copy(sugarText = it)) },
                label = stringResource(R.string.field_sugar),
                modifier = Modifier.weight(1f),
            )
            NumericField(
                value = draft.sodiumText,
                onValueChange = { onDraftChange(draft.copy(sodiumText = it)) },
                label = stringResource(R.string.field_sodium),
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun NumericField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}
