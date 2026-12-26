package com.vayunmathur.games.wordmaker.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.games.wordmaker.data.CrosswordData
import com.vayunmathur.games.wordmaker.data.WheelSpacing
import com.vayunmathur.games.wordmaker.platform.WordGameActions
import com.vayunmathur.games.wordmaker.ui.components.CompetitiveStatusBar
import com.vayunmathur.games.wordmaker.ui.components.DailyStatusBar
import com.vayunmathur.games.wordmaker.ui.components.LetterChooser
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.delay

/**
 * Status bars plus the letter wheel below the board, extracted from
 * [WordGameScreen] to keep that file under the length limit.
 * Behavior identical — only moved.
 */
@Composable
fun WordGameWheel(
    isCompetitive: Boolean,
    isDaily: Boolean,
    competitiveScore: Int,
    /** Epoch millis the competitive timer runs out; 0 when no timer runs. */
    competitiveDeadline: Long,
    dailyStreak: Long,
    wheelHeight: Dp,
    isWon: Boolean,
    timedOut: Boolean,
    currentLevel: Int,
    actions: WordGameActions,
    shuffledLetters: List<ChooserLetter>,
    onShuffle: () -> Unit,
    tapToSpell: Boolean,
    wheelSpacing: WheelSpacing,
    crosswordData: CrosswordData,
    foundWords: Set<String>,
    bonusWords: Set<String>,
    animations: WordPlaceAnimations,
    density: Density,
    wordShakeAnim: Animatable<Float, AnimationVector1D>,
    bonusShakeAnim: Animatable<Float, AnimationVector1D>,
    onWordBoxPositioned: (Offset) -> Unit,
    onLetterPositioned: (Int, Offset) -> Unit,
    sideBySide: Boolean = false,
    onWordFeedback: (WordFeedbackKind, String) -> Unit = { _, _ -> },
    initialSelectedIndices: List<Int> = emptyList(),
) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isCompetitive) {
            CompetitiveCountdown(
                score = competitiveScore,
                deadline = competitiveDeadline,
                running = !isWon && !timedOut,
            )
        } else if (isDaily) {
            DailyStatusBar(streak = dailyStreak)
        }
        Spacer(modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier.height(wheelHeight),
            contentAlignment = Alignment.Center,
        ) {
            if (isWon && isDaily) {
                Text(
                    stringResource(R.string.daily_come_back_tomorrow),
                    modifier =
                        Modifier
                            .padding(horizontal = 16.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
            } else if (isWon && !isCompetitive) {
                val levelCompleteText = stringResource(R.string.a11y_level_complete, currentLevel)
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier =
                            Modifier
                                .size(1.dp)
                                .semantics {
                                    liveRegion = LiveRegionMode.Polite
                                    contentDescription = levelCompleteText
                                },
                    )
                    Button(onClick = { actions.saveLevel(currentLevel + 1) }) {
                        Text(stringResource(R.string.next_level))
                    }
                }
            } else if (isCompetitive && (isWon || timedOut)) {
                // Level finished — the between-levels lobby (WordMakerGameLoader) takes over.
            } else {
                LetterChooser(
                    letters = shuffledLetters,
                    tapToSpell = tapToSpell,
                    wheelSpacing = wheelSpacing,
                    onShuffle = onShuffle,
                    onWordSubmitted =
                        wordSubmitHandler(
                            crosswordData = crosswordData,
                            foundWords = foundWords,
                            bonusWords = bonusWords,
                            pendingSolutionWords = animations.pendingSolutionWords,
                            queuedBonusWords = animations.queuedBonusWords,
                            actions = actions,
                            density = density,
                            wordShakeAnim = wordShakeAnim,
                            bonusShakeAnim = bonusShakeAnim,
                            onAnimateSolution = animations.enqueueSolution,
                            onAnimateBonus = animations.enqueueBonus,
                            onFeedback = onWordFeedback,
                        ),
                    onWordBoxPositioned = onWordBoxPositioned,
                    onLetterPositioned = onLetterPositioned,
                    // Read in the word box's graphicsLayer, not here: reading the shake value
                    // in composition recomposed the whole wheel on every shake frame.
                    wordShakeTranslation = { wordShakeAnim.value },
                    initialSelectedIndices = initialSelectedIndices,
                )
            }
        }
        if (sideBySide) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

/**
 * Competitive score and countdown. The countdown ticks locally, so only this bar recomposes
 * as the seconds run down, not the screen. It stops (frozen) once the level is over.
 */
@Composable
private fun CompetitiveCountdown(
    score: Int,
    deadline: Long,
    running: Boolean,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(deadline, running) {
        // One fresh reading even when stopping, so the frozen value is the moment it ended.
        now = System.currentTimeMillis()
        while (running && deadline > 0L && now < deadline) {
            delay(COUNTDOWN_TICK_MS)
            now = System.currentTimeMillis()
        }
    }
    CompetitiveStatusBar(
        score = score,
        remainingTimeMs = if (deadline > 0L) (deadline - now).coerceAtLeast(0L) else 0L,
    )
}

private const val COUNTDOWN_TICK_MS = 200L
