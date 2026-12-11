package com.vayunmathur.games.wordmaker.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.library.ui.Badge
import com.vayunmathur.library.ui.BadgedBox
import com.vayunmathur.library.ui.FilledIconButton
import com.vayunmathur.library.ui.IconBook
import com.vayunmathur.library.ui.IconHelp
import com.vayunmathur.library.ui.Text
import kotlinx.coroutines.delay

/** Corner buttons (bonus words, hint) with the hint cooldown timer. */
@Composable
fun BoxScope.WordGameCornerButtons(
    isWon: Boolean,
    isCompetitive: Boolean,
    bonusWords: Set<String>,
    /** Current shake offset, read in the draw layer so a shake does not recompose. */
    bonusShake: () -> Float,
    onOpenBonusWords: () -> Unit,
    /** Receives the bonus button's centre in root coordinates. */
    onBonusButtonPositioned: (Offset) -> Unit,
    /** Epoch millis until which the hint is cooling down; 0 means available. */
    hintCooldownEnd: Long,
    onOpenHint: () -> Unit,
) {
    val bonusStateDesc =
        if (bonusWords.isNotEmpty()) {
            pluralStringResource(R.plurals.bonus_words_title, bonusWords.size, bonusWords.size)
        } else {
            null
        }
    Box(
        modifier =
            Modifier
                .align(Alignment.BottomStart)
                // Same 16 dp inset as the hint button opposite, so the two corner buttons line up
                // (the extra 32 dp bottom padding left the bonus button floating higher).
                .padding(16.dp)
                // Report the button's centre, the bonus flight's landing point. Measured outside
                // the shake layer, so a shake does not move the target.
                .onGloballyPositioned {
                    onBonusButtonPositioned(it.localToRoot(Offset(it.size.width / 2f, it.size.height / 2f)))
                }.graphicsLayer {
                    translationX = bonusShake()
                },
    ) {
        // Badge: how many bonus words this puzzle has so far (#915).
        BadgedBox(
            badge = {
                if (bonusWords.isNotEmpty()) {
                    Badge { Text(bonusBadgeText(bonusWords.size)) }
                }
            },
        ) {
            FilledIconButton(
                onClick = onOpenBonusWords,
                enabled = bonusWords.isNotEmpty(),
                modifier =
                    Modifier.semantics {
                        if (bonusStateDesc != null) stateDescription = bonusStateDesc
                    },
            ) {
                IconBook(contentDescription = stringResource(R.string.bonus_words))
            }
        }
    }

    if (!isWon && !isCompetitive) {
        HintButton(
            cooldownEnd = hintCooldownEnd,
            onOpenHint = onOpenHint,
            modifier =
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
        )
    }
}

/**
 * The hint button with its cooldown timer. The cooldown clock ticks here, not in the screen:
 * as screen state it recomposed the whole game ten times a second.
 */
@Composable
private fun HintButton(
    cooldownEnd: Long,
    onOpenHint: () -> Unit,
    modifier: Modifier,
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(cooldownEnd) {
        while (true) {
            now = System.currentTimeMillis()
            if (now >= cooldownEnd) break
            delay(COOLDOWN_TICK_MS)
        }
    }
    val hintEnabled by remember(cooldownEnd) { derivedStateOf { now >= cooldownEnd } }
    val cooldownSeconds by remember(cooldownEnd) {
        derivedStateOf {
            val remaining = cooldownEnd - now
            if (remaining <= 0L) 0 else ((remaining + MILLIS_PER_SECOND - 1L) / MILLIS_PER_SECOND).toInt()
        }
    }
    val cooldownStateDesc =
        if (cooldownSeconds > 0) {
            pluralStringResource(R.plurals.a11y_hint_cooldown, cooldownSeconds, cooldownSeconds)
        } else {
            null
        }
    Box(modifier) {
        FilledIconButton(
            onClick = onOpenHint,
            enabled = hintEnabled,
            modifier =
                Modifier.semantics {
                    if (cooldownStateDesc != null) stateDescription = cooldownStateDesc
                },
        ) {
            // The button's disabled colours already dim the icon during the cooldown; a
            // second 0.5 alpha on top made it nearly invisible.
            IconHelp(contentDescription = stringResource(R.string.cd_hint))
        }
        // Cooldown is encoded by the button's disabled state; no spinner overlay.
    }
}

private const val COOLDOWN_TICK_MS = 100L
private const val MILLIS_PER_SECOND = 1_000L

/** Most bonus words the badge spells out; beyond it shows "99+". */
private const val BONUS_BADGE_MAX = 99

/** Badge text for [count] bonus words: the number, capped at "99+". */
internal fun bonusBadgeText(count: Int): String = if (count > BONUS_BADGE_MAX) "$BONUS_BADGE_MAX+" else count.toString()
