package com.vayunmathur.tuner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DesktopMaxWidthContainer
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.OutlinedButton
import com.vayunmathur.library.ui.Spacing
import com.vayunmathur.library.ui.Text
import com.vayunmathur.library.ui.TextButton
import com.vayunmathur.library.ui.isCompactHeight
import com.vayunmathur.library.ui.isExpandedWidth
import com.vayunmathur.library.ui.isMediumWidth
import com.vayunmathur.tuner.R
import com.vayunmathur.tuner.data.InstrumentKind
import com.vayunmathur.tuner.domain.ChordLabel
import com.vayunmathur.tuner.domain.ChordName
import com.vayunmathur.tuner.domain.ChordPresentation
import com.vayunmathur.tuner.domain.ChordReading
import com.vayunmathur.tuner.domain.ChordTier
import com.vayunmathur.tuner.domain.spell
import com.vayunmathur.tuner.domain.spellPitchClass
import com.vayunmathur.tuner.platform.TunerUiState

/**
 * The polyphonic tab.
 *
 * The layout follows the honest ordering of what the app knows: the **notes** are a measurement
 * and come with the keyboard; the **chord name** is an interpretation layered on top and is
 * withheld, hedged or shown twice according to [ChordPresentation]; the **fret diagram** is only
 * a suggestion, because which position was fingered is not recoverable from audio at all.
 */
@Composable
fun ChordScreen(
    state: TunerUiState,
    onRetry: (() -> Unit)? = null,
    onSelectInstrument: (String) -> Unit,
) {
    val useWideLayout = isExpandedWidth() || (isMediumWidth() && isCompactHeight())
    AppScaffold(
        title = stringResource(R.string.tab_chord),
        actions = { InstrumentMenu(state, onSelectInstrument) },
    ) { padding ->
        val reading = state.chord.reading
        val label = reading?.label ?: ChordLabel.Silent
        val presentation = reading?.presentation ?: ChordPresentation.LISTENING
        val ambiguous = label as? ChordLabel.Ambiguous
        val labelKey = ambiguous?.let { "${it.primary}:${it.secondary}" }.orEmpty()

        // Which reading of an ambiguous chord the diagrams below belong to. Local, because
        // it is a way of looking at one frame, not a change to what was detected.
        var showSecondary by rememberSaveable(labelKey) { mutableStateOf(false) }
        val chosen: ChordName? =
            when {
                ambiguous != null -> if (showSecondary) ambiguous.secondary else ambiguous.primary
                label is ChordLabel.Chord -> label.name
                else -> null
            }
        val hasNotes = reading != null && reading.notes.isNotEmpty()
        val hasShapes = state.instrument.kind == InstrumentKind.FRETTED && chosen != null
        val voicings = if (showSecondary) state.chord.alternateVoicings else state.chord.voicings

        if (useWideLayout && (hasNotes || hasShapes)) {
            DesktopMaxWidthContainer(
                modifier = Modifier.padding(padding),
                maxWidth = WIDE_CONTENT_MAX_WIDTH,
            ) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(Spacing.xl),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xl),
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        ChordHeadlineSection(
                            state = state,
                            reading = reading,
                            label = label,
                            presentation = presentation,
                            showSecondary = showSecondary,
                            onToggleSecondary = { showSecondary = !showSecondary },
                            onRetry = onRetry,
                        )
                        if (hasNotes && hasShapes) {
                            DetectedNotesCard(state, reading)
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(Spacing.lg),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (hasShapes) {
                            ChordShapesPager(state, voicings, chosen)
                        } else if (hasNotes) {
                            DetectedNotesCard(state, reading)
                        }
                    }
                }
            }
        } else {
            DesktopMaxWidthContainer(Modifier.padding(padding)) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(Spacing.lg),
                    verticalArrangement = Arrangement.spacedBy(Spacing.lg),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ChordHeadlineSection(
                        state = state,
                        reading = reading,
                        label = label,
                        presentation = presentation,
                        showSecondary = showSecondary,
                        onToggleSecondary = { showSecondary = !showSecondary },
                        onRetry = onRetry,
                    )
                    if (hasNotes) {
                        DetectedNotesCard(state, reading)
                    }
                    if (hasShapes) {
                        ChordShapesPager(state, voicings, chosen)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChordHeadlineSection(
    state: TunerUiState,
    reading: ChordReading?,
    label: ChordLabel,
    presentation: ChordPresentation,
    showSecondary: Boolean,
    onToggleSecondary: () -> Unit,
    onRetry: (() -> Unit)?,
) {
    val ambiguous = label as? ChordLabel.Ambiguous
    val headline =
        when {
            reading == null && state.failure != null -> stringResource(R.string.capture_unavailable)
            reading == null && !state.listening -> stringResource(R.string.not_listening)
            else -> headlineText(label, presentation, showSecondary)
        }
    val headlineColor =
        when {
            reading == null && state.failure != null -> MaterialTheme.colorScheme.error
            presentation == ChordPresentation.CONFIDENT -> MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }

    Text(
        text = headline,
        style = MaterialTheme.typography.displaySmall,
        textAlign = TextAlign.Center,
        color = headlineColor,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )

    if (reading == null && state.failure != null && onRetry != null) {
        OutlinedButton(
            onClick = onRetry,
            modifier = Modifier.defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET),
        ) {
            Text(
                text = stringResource(R.string.retry),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (ambiguous != null) {
        val other = chordText(if (showSecondary) ambiguous.primary else ambiguous.secondary)
        Text(
            text = stringResource(R.string.chord_alternate, other),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.instrument.kind == InstrumentKind.FRETTED) {
            TextButton(
                onClick = onToggleSecondary,
                modifier = Modifier.defaultMinSize(minWidth = MIN_TOUCH_TARGET, minHeight = MIN_TOUCH_TARGET),
            ) {
                Text(
                    text = stringResource(R.string.chord_show_other, other),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    if (presentation == ChordPresentation.UNCERTAIN) {
        Text(
            text = stringResource(R.string.confidence_low),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.tertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

    if (reading != null &&
        reading.tier == ChordTier.PROVISIONAL &&
        presentation != ChordPresentation.LISTENING
    ) {
        Text(
            text = stringResource(R.string.confidence_settling),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.tertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DetectedNotesCard(
    state: TunerUiState,
    reading: ChordReading,
) {
    // The note list and the keyboard are the measurement, so they survive every state
    // above "listening" - including the ones where the name is withheld.
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.notes_detected),
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                text = reading.notes.joinToString(SEPARATOR) { spell(it.midi).toString() },
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            // The keyboard belongs to keyboard instruments only. A fretted
            // instrument's diagram is the chord box below, which needs a name.
            if (state.instrument.kind == InstrumentKind.KEYBOARD) {
                PianoKeyboard(reading.notes.map { it.midi })
            }
        }
    }
}

@Composable
private fun headlineText(
    label: ChordLabel,
    presentation: ChordPresentation,
    showSecondary: Boolean = false,
): String =
    when {
        presentation == ChordPresentation.LISTENING -> stringResource(R.string.chord_prompt)
        presentation == ChordPresentation.NOTES_ONLY -> stringResource(R.string.chord_unsure)
        label is ChordLabel.SingleNote -> spell(label.midi).toString()
        label is ChordLabel.Interval -> stringResource(intervalLabel(label.semitones))
        label is ChordLabel.Ambiguous -> chordText(if (showSecondary) label.secondary else label.primary)
        label is ChordLabel.Chord -> chordText(label.name)
        else -> stringResource(R.string.chord_unsure)
    }

/** Chord symbols are notation rather than prose, so they are built rather than translated. */
internal fun chordText(name: ChordName): String {
    val head = spellPitchClass(name.root) + name.quality.symbol
    return name.bass?.let { "$head/${spellPitchClass(it)}" } ?: head
}

private fun intervalLabel(semitones: Int): Int =
    when (semitones) {
        1 -> R.string.interval_minor_second
        2 -> R.string.interval_major_second
        3 -> R.string.interval_minor_third
        4 -> R.string.interval_major_third
        5 -> R.string.interval_perfect_fourth
        6 -> R.string.interval_tritone
        7 -> R.string.interval_perfect_fifth
        8 -> R.string.interval_minor_sixth
        9 -> R.string.interval_major_sixth
        10 -> R.string.interval_minor_seventh
        11 -> R.string.interval_major_seventh
        else -> R.string.interval_unison
    }

private const val SEPARATOR = "  "
private val WIDE_CONTENT_MAX_WIDTH = 1040.dp
private val MIN_TOUCH_TARGET = 48.dp
