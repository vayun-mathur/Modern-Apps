package com.vayunmathur.games.wordmaker.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.vayunmathur.games.wordmaker.R
import com.vayunmathur.games.wordmaker.data.GameMode
import com.vayunmathur.games.wordmaker.platform.WordGameActions
import com.vayunmathur.games.wordmaker.platform.WordGameUiState
import com.vayunmathur.games.wordmaker.ui.components.CrosswordBoard
import com.vayunmathur.games.wordmaker.ui.components.WordMakerModeChooser
import com.vayunmathur.library.ui.AppBarAlignment
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.DesktopContentMaxWidth
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.game.GameTopBarActions
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import kotlinx.coroutines.delay

/** Room above the wheel for the formed-word box and its padding. */
private val WHEEL_HEADROOM = 70.dp

/** Width of the two side columns LetterChooser keeps beside the wheel (56.dp each). */
private val WHEEL_SIDE_COLUMNS = 112.dp

/** Maximum play-area width on expanded tablets and desktop windows in side-by-side layout. */
private val EXPANDED_GAME_MAX_WIDTH = 1080.dp

/** Longest single wait of the competitive timer before it re-reads the wall clock. */
private const val MAX_TIMER_WAIT_MS = 1_000L

@Composable
fun WordGameScreen(
    state: WordGameUiState,
    actions: WordGameActions,
    onOpenGameCenter: () -> Unit,
    onOpenSettings: () -> Unit,
    initialSelectedIndices: List<Int> = emptyList(),
) {
    val crosswordData = state.crosswordData
    val currentLevel = state.currentLevel
    val foundWords = state.foundWords
    val bonusWords = state.bonusWords
    val tapToSpell = state.tapToSpell
    val wheelSpacing = state.wheelSpacing
    val revealedHints = state.revealedHints
    val hintCooldownEnd = state.hintCooldownEnd
    val gameMode = state.gameMode
    val competitiveScore = state.competitiveScore
    val competitiveLevelNumber = state.competitiveLevelNumber
    val competitiveDeadline = state.competitiveDeadline
    val isCompetitive = gameMode == GameMode.COMPETITIVE
    val isDaily = gameMode == GameMode.DAILY
    val levelKey =
        when (gameMode) {
            GameMode.COMPETITIVE -> "c$competitiveLevelNumber"
            GameMode.DAILY -> "d${state.dailyDay}"
            GameMode.CASUAL -> "n$currentLevel"
        }
    var showBonusWordsDialog by rememberSaveable(levelKey) { mutableStateOf(false) }
    var showHintDialog by rememberSaveable(levelKey) { mutableStateOf(false) }
    var timedOut by rememberSaveable(levelKey) { mutableStateOf(false) }
    val density = LocalDensity.current
    val context = LocalContext.current
    var rootOffset by remember { mutableStateOf(Offset.Zero) }
    var definitionWord by rememberSaveable(levelKey) { mutableStateOf<String?>(null) }
    var wordWithDefinition by remember(levelKey) { mutableStateOf<Pair<String, List<String>>?>(null) }
    var wordFeedbackAnnouncement by remember(levelKey) { mutableStateOf("") }

    LaunchedEffect(definitionWord) {
        val word = definitionWord
        if (word == null) {
            wordWithDefinition = null
        } else {
            val definition = actions.loadDefinition(word)
            if (definitionWord == word) {
                wordWithDefinition = word to definition
            }
        }
    }

    // Animation state: solution and bonus word-place flights queue up (#807) so a fast
    // second word waits for the first flight to finish instead of cancelling it.
    var wordBoxOffset by remember(levelKey) { mutableStateOf(Offset.Zero) }
    var bonusButtonCenter by remember(levelKey) { mutableStateOf(Offset.Zero) }
    // Plain maps, not Compose state: every cell reports its position on every frame of a
    // pinch, and every letter on every frame of a shuffle, but only the start of a flight reads
    // them. As state, each report copied the whole map and recomposed the screen.
    val crosswordCellPositions = remember(levelKey) { HashMap<Pair<Int, Int>, Offset>() }
    val letterChooserPositions = remember(levelKey) { HashMap<Int, Offset>() }
    val wordPlaceAnimations =
        rememberWordPlaceAnimations(
            levelKey = levelKey,
            crosswordData = crosswordData,
            foundWords = foundWords,
            density = density,
            rootOffset = rootOffset,
            letterChooserPositions = letterChooserPositions,
            crosswordCellPositions = crosswordCellPositions,
        )

    // Animatables for shaking (we'll animate them directly when submission fails)
    val wordShakeAnim = remember { Animatable(0f) }
    val bonusShakeAnim = remember { Animatable(0f) }

    var scale by remember { mutableFloatStateOf(1f) }
    val baseLetters = crosswordData.lettersInChooser
    val lettersSignature = remember(baseLetters) { baseLetters.joinToString("") }
    var letterOrder by rememberSaveable(levelKey, lettersSignature) {
        mutableStateOf(IntArray(baseLetters.size) { it })
    }
    val shuffledLetters =
        remember(baseLetters, letterOrder) {
            val validOrder =
                if (letterOrder.size == baseLetters.size && letterOrder.all { it in baseLetters.indices }) {
                    letterOrder
                } else {
                    IntArray(baseLetters.size) { it }
                }
            validOrder.map { idx -> ChooserLetter(idx, baseLetters[idx]) }
        }

    val isWon = crosswordData.winsWith(foundWords)

    // Only waits for the deadline; it writes no state per tick (the countdown text ticks on its
    // own inside the wheel), so the screen is not recomposed five times a second. Wall-clock
    // checks at most a second apart, so a device that slept past the deadline times out on wake.
    LaunchedEffect(competitiveDeadline, isCompetitive, isWon, levelKey) {
        if (!isCompetitive || isWon || competitiveDeadline <= 0L) return@LaunchedEffect
        while (true) {
            val left = competitiveDeadline - System.currentTimeMillis()
            if (left <= 0L) break
            delay(left.coerceAtMost(MAX_TIMER_WAIT_MS))
        }
        timedOut = true
        actions.onCompetitiveTimeout()
    }

    val isExpanded = isExpandedWidth()
    val isShort = isCompactHeight()

    AppScaffold(
        modifier = Modifier.fillMaxSize(),
        title = {
            WordMakerModeChooser(
                selected = gameMode,
                onSelected = { actions.setGameMode(it) },
                levelNumber = currentLevel,
            )
        },
        actions = {
            GameTopBarActions(
                onOpenGameCenter = onOpenGameCenter,
                onOpenSettings = onOpenSettings,
            )
        },
        alignment = AppBarAlignment.Center,
    ) { innerPadding ->
        // Expanded windows (landscape tablets, desktop) use a wider measure so the
        // board and wheel sit comfortably side-by-side without stretching across an
        // ultra-wide monitor; portrait/medium windows cap at the standard measure.
        DesktopMaxWidthContainer(
            modifier = Modifier.padding(innerPadding),
            maxWidth = if (isExpanded) EXPANDED_GAME_MAX_WIDTH else DesktopContentMaxWidth,
        ) {
            // Side-by-side on Expanded windows (tablets, desktops) and on short
            // landscape windows (landscape phones under 480.dp tall) where stacking
            // would crush the board. Portrait windows stay stacked even when short
            // (portrait split-screen and compact portrait test windows).
            BoxWithConstraints(
                modifier =
                    Modifier
                        .padding(bottom = 32.dp)
                        .fillMaxSize()
                        .onGloballyPositioned {
                            rootOffset = it.localToRoot(Offset.Zero)
                        },
            ) {
                val sideBySide = isExpanded || (isShort && maxWidth > maxHeight)
                val wheelHeight = wheelSpacing.boxSize + WHEEL_HEADROOM
                // The wheel column's natural width: the wheel box plus the side
                // columns LetterChooser keeps for its buttons. Capped at half the
                // window so the board keeps a usable share beside it.
                val wheelColumnWidth = minOf(wheelSpacing.boxSize + WHEEL_SIDE_COLUMNS, maxWidth / 2)
                val boardContent: @Composable () -> Unit = {
                    // Fills whatever box it is given and re-fits its zoom to that
                    // box on every layout (see CrosswordBoard), so rotation and
                    // the side-by-side split need no size maths here.
                    CrosswordBoard(
                        foundWords = foundWords,
                        revealedHints = revealedHints,
                        crosswordData = crosswordData,
                        hiddenWords = wordPlaceAnimations.flyingSolutionWords,
                        onCellPositioned = { position, offset -> crosswordCellPositions[position] = offset },
                        onCellClicked = { row, col ->
                            val word = crosswordData.getWordAt(row, col, foundWords)
                            if (word != null && word in foundWords) {
                                definitionWord = word
                            }
                        },
                        scaleUpdated = { scale = it },
                    )
                }
                val wheelContent: @Composable () -> Unit = {
                    WordGameWheel(
                        isCompetitive = isCompetitive,
                        isDaily = isDaily,
                        competitiveScore = competitiveScore,
                        competitiveDeadline = competitiveDeadline,
                        dailyStreak = state.dailyStreak,
                        wheelHeight = wheelHeight,
                        isWon = isWon,
                        timedOut = timedOut,
                        currentLevel = currentLevel,
                        actions = actions,
                        shuffledLetters = shuffledLetters,
                        onShuffle = {
                            val current = letterOrder.toList()
                            var next = current.shuffled()
                            while (next == current && current.size > 1) {
                                next = current.shuffled()
                            }
                            letterOrder = next.toIntArray()
                        },
                        tapToSpell = tapToSpell,
                        wheelSpacing = wheelSpacing,
                        crosswordData = crosswordData,
                        foundWords = foundWords,
                        bonusWords = bonusWords,
                        animations = wordPlaceAnimations,
                        density = density,
                        wordShakeAnim = wordShakeAnim,
                        bonusShakeAnim = bonusShakeAnim,
                        onWordBoxPositioned = { wordBoxOffset = it },
                        onLetterPositioned = { id, offset -> letterChooserPositions[id] = offset },
                        sideBySide = sideBySide,
                        onWordFeedback = { kind, word ->
                            val resId =
                                when (kind) {
                                    WordFeedbackKind.SOLUTION -> R.string.a11y_word_found
                                    WordFeedbackKind.BONUS -> R.string.a11y_bonus_word_found
                                    WordFeedbackKind.ALREADY_FOUND -> R.string.a11y_word_already_found
                                    WordFeedbackKind.INVALID -> R.string.a11y_word_invalid
                                }
                            wordFeedbackAnnouncement = context.getString(resId, word)
                        },
                        initialSelectedIndices = initialSelectedIndices,
                    )
                }

                if (sideBySide) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Box(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            boardContent()
                        }
                        // The wheel column is only as tall as the window, so its
                        // fixed wheelHeight box is coerced down and LetterChooser
                        // fits the wheel to what it actually gets.
                        Box(
                            modifier = Modifier.width(wheelColumnWidth).fillMaxHeight(),
                        ) {
                            wheelContent()
                        }
                    }
                } else {
                    // Puzzle board occupies the space above the letter wheel so it
                    // stays vertically centred there. The wheel below reserves its
                    // own height.
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(bottom = wheelHeight),
                        contentAlignment = Alignment.Center,
                    ) {
                        boardContent()
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        wheelContent()
                    }
                }

                if (wordFeedbackAnnouncement.isNotEmpty()) {
                    Box(
                        modifier =
                            Modifier
                                .size(1.dp)
                                .semantics {
                                    liveRegion = LiveRegionMode.Polite
                                    contentDescription = wordFeedbackAnnouncement
                                },
                    )
                }

                WordGameCornerButtons(
                    isWon = isWon,
                    isCompetitive = isCompetitive,
                    bonusWords = bonusWords,
                    bonusShake = { bonusShakeAnim.value },
                    onOpenBonusWords = { showBonusWordsDialog = true },
                    onBonusButtonPositioned = { bonusButtonCenter = it },
                    hintCooldownEnd = hintCooldownEnd,
                    onOpenHint = { showHintDialog = true },
                )

                WordGameOverlays(
                    showHintDialog = showHintDialog,
                    onDismissHint = { showHintDialog = false },
                    crosswordData = crosswordData,
                    foundWords = foundWords,
                    revealedHints = revealedHints,
                    actions = actions,
                    showBonusWordsDialog = showBonusWordsDialog,
                    onDismissBonusWords = { showBonusWordsDialog = false },
                    bonusWords = bonusWords,
                    wordWithDefinition = wordWithDefinition,
                    onDismissDefinition = {
                        definitionWord = null
                        wordWithDefinition = null
                    },
                    animatedWord = wordPlaceAnimations.activeBonusWord,
                    animationProgress = wordPlaceAnimations.bonusProgress,
                    wordBoxOffset = { wordBoxOffset },
                    bonusButtonCenter = { bonusButtonCenter },
                    rootOffset = rootOffset,
                    animatedLetters = wordPlaceAnimations.animatedLetters,
                    scale = { scale },
                )
            }
        }
    }
}
