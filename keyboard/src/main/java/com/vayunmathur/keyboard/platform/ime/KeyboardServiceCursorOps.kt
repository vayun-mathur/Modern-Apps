package com.vayunmathur.keyboard.platform.ime

import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/**
 * Space-bar cursor slide split from KeyboardService (LargeClass/TooManyFunctions):
 * dragging across the space bar moves the field's cursor instead of typing spaces.
 */

internal fun KeyboardService.onSpaceCursorMove(steps: Int) {
    if (steps == 0) return
    feedback()
    // While emoji search is borrowing the letter keys there is no field cursor to
    // slide — the query owns the keyboard (see onSpace, which types into it).
    if (kbState.emojiQuery != null) return
    val ic = currentInputConnection ?: return
    onSpaceCursorMove(ic, steps)
}

/** Cursor move against an explicit connection, so tests can drive it with a fake field. */
internal fun KeyboardService.onSpaceCursorMove(
    ic: InputConnection,
    steps: Int,
) {
    if (steps == 0) return
    // Settle any open composition first, the way onEnter/onSpace do: the cursor
    // cannot slide out from under an underlined word and leave it half-committed.
    finishComposition(ic)
    commitCurrentWord(ic, autoCorrect = false)

    // The only trustworthy cursor and bounds are the field's own: the mirror in
    // `before` tracks text, not a selection the app may have moved, and
    // EditorInfo only remembers where the selection started. When the field
    // cannot say where the cursor is or how much text there is, do nothing
    // rather than guess a setSelection target.
    val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull() ?: return
    val text = extracted.text ?: return
    val selStart = extracted.selectionStart
    val selEnd = extracted.selectionEnd
    if (selStart < 0 || selEnd < 0) return
    // A selection collapses to the edge the slide heads toward, then steps from there.
    val cursor =
        when {
            selStart == selEnd -> selStart
            steps > 0 -> maxOf(selStart, selEnd)
            else -> minOf(selStart, selEnd)
        }
    // Steps are characters (code points), not UTF-16 units, so sliding past an
    // emoji moves over it whole instead of landing between its surrogates.
    val target =
        runCatching {
            Character.offsetByCodePoints(text, cursor.coerceIn(0, text.length), steps)
        }.getOrElse {
            (cursor + steps).coerceIn(0, text.length)
        }.coerceIn(0, text.length)
    if (target == selStart && target == selEnd) return
    if (!runCatching { ic.setSelection(target, target) }.getOrDefault(false)) return
    // The mirror no longer knows what precedes the cursor; reseed only where it is.
    before.onStartInput(target, target)
    kbState.suggestions = emptyList()
    updateAutoCapShift()
}
