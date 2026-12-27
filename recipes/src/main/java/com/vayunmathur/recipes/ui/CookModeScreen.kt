package com.vayunmathur.recipes.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.CardDefaults
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.ExpandVisibility
import com.vayunmathur.library.ui.ExperimentalMaterial3Api
import com.vayunmathur.library.ui.FilledTonalButton
import com.vayunmathur.library.ui.IconTimer
import com.vayunmathur.library.ui.LinearProgressIndicator
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.recipes.R
import com.vayunmathur.recipes.domain.IngredientScaler
import com.vayunmathur.recipes.domain.RecipeItem
import com.vayunmathur.recipes.domain.StepTimerParser
import com.vayunmathur.recipes.platform.ActiveCookTimer
import com.vayunmathur.recipes.ui.components.CookTimerBar

/** Callbacks surfaced by [CookModeScreen]. */
data class CookModeActions(
    val onNavigateBack: () -> Unit,
    val onStartTimer: (String, Long) -> Unit,
    val onToggleTimer: (String) -> Unit,
    val onResetTimer: (String) -> Unit,
    val onDismissTimer: (String) -> Unit,
)

/**
 * Hands-free step-by-step Cook Mode: holds `FLAG_KEEP_SCREEN_ON` while active, renders large
 * readable instructions, extracts one-tap countdown timers directly from each step, and
 * provides a collapsible scaled-ingredient reference card.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CookModeScreen(
    recipe: RecipeItem?,
    scaleFactor: Double,
    activeTimers: List<ActiveCookTimer>,
    actions: CookModeActions,
) {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    val steps = recipe?.steps.orEmpty()
    var stepIndex by rememberSaveable(recipe?.key) { mutableIntStateOf(0) }
    var showIngredients by rememberSaveable { mutableStateOf(false) }
    val safeIndex = if (steps.isEmpty()) 0 else stepIndex.coerceIn(0, steps.lastIndex)
    val currentStep = steps.getOrNull(safeIndex).orEmpty()
    val parsedTimers = remember(currentStep) { StepTimerParser.extractTimers(currentStep) }
    val scaledIngredients =
        remember(recipe, scaleFactor) {
            recipe?.let { IngredientScaler.scaleIngredients(it.ingredients, scaleFactor) }.orEmpty()
        }

    AppScaffold(
        title = recipe?.title ?: stringResource(R.string.cook_mode_title),
        subtitle = stringResource(R.string.cook_keep_screen_on),
        onNavigateBack = actions.onNavigateBack,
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (steps.isNotEmpty()) {
                    val progress = (safeIndex + 1).toFloat() / steps.size.toFloat()
                    Text(
                        text = stringResource(R.string.cook_keep_screen_on),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.cook_step_counter, safeIndex + 1, steps.size),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors =
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            ),
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text(
                                text = currentStep,
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            if (parsedTimers.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    parsedTimers.forEach { parsed ->
                                        FilledTonalButton(
                                            onClick = {
                                                actions.onStartTimer(parsed.label, parsed.durationSeconds)
                                            },
                                        ) {
                                            IconTimer()
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.cook_start_timer, parsed.label))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(
                            onClick = { stepIndex = (safeIndex - 1).coerceAtLeast(0) },
                            enabled = safeIndex > 0,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.cook_previous_step))
                        }
                        Button(
                            onClick = {
                                if (safeIndex < steps.lastIndex) {
                                    stepIndex = safeIndex + 1
                                } else {
                                    actions.onNavigateBack()
                                }
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                stringResource(
                                    if (safeIndex < steps.lastIndex) R.string.cook_next_step else R.string.cook_finish,
                                ),
                            )
                        }
                    }
                }

                if (activeTimers.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.cook_active_timers),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    activeTimers.forEach { timer ->
                        CookTimerBar(
                            timer = timer,
                            onToggle = { actions.onToggleTimer(timer.id) },
                            onReset = { actions.onResetTimer(timer.id) },
                            onDismiss = { actions.onDismissTimer(timer.id) },
                        )
                    }
                }

                if (scaledIngredients.isNotEmpty()) {
                    TextButton(onClick = { showIngredients = !showIngredients }) {
                        Text(
                            stringResource(
                                if (showIngredients) R.string.cook_hide_ingredients else R.string.cook_show_ingredients,
                            ),
                        )
                    }
                    ExpandVisibility(visible = showIngredients) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors =
                                CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                ),
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                scaledIngredients.forEach { line ->
                                    Text(text = "• $line", style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
