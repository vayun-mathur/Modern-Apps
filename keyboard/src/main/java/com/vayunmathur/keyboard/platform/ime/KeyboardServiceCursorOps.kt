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

/**
 * Selection range a backspace swipe covers: [steps] characters (code points,
 * negative is backwards) either way from [anchor], clamped to the text.
 * Stepping by code points keeps an emoji whole, the way the cursor slide does.
 */
internal fun backspaceSwipeSelection(text: CharSequence, anchor: Int, steps: Int): Pair<Int, Int> {
    val start = anchor.coerceIn(0, text.length)
    val target =
        runCatching {
            Character.offsetByCodePoints(text, start, steps)
        }.getOrElse {
            (start + steps).coerceIn(0, text.length)
        }.coerceIn(0, text.length)
    return minOf(start, target) to maxOf(start, target)
}

internal fun KeyboardService.onBackspaceSwipeSelect(steps: Int) {
    // While emoji search is borrowing the letter keys there is no field
    // selection to extend — the query owns the keyboard (see onSpaceCursorMove).
    if (kbState.emojiQuery != null) return
    val ic = currentInputConnection ?: return
    onBackspaceSwipeSelect(ic, steps)
}

/** Swipe-select against an explicit connection, so tests can drive it with a fake field. */
internal fun KeyboardService.onBackspaceSwipeSelect(
    ic: InputConnection,
    steps: Int,
) {
    if (kbState.emojiQuery != null) return
    // Settle any open composition first, the way onSpaceCursorMove does: the
    // anchor must be a position in final text, not inside an underlined word.
    finishComposition(ic)
    commitCurrentWord(ic, autoCorrect = false)

    // Same authority as the cursor slide: the field's own extracted text and
    // selection. When it cannot report either, do nothing rather than guess.
    val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull() ?: return
    val text = extracted.text ?: return
    val selStart = extracted.selectionStart
    val selEnd = extracted.selectionEnd
    if (selStart < 0 || selEnd < 0) return
    // The first call of a swipe captures the anchor — the cursor (selection
    // end) where the gesture started, before we have set any selection of our
    // own. Later calls re-extend from it; the gesture's release clears it.
    val anchor = backspaceSwipeAnchor ?: selEnd.coerceIn(0, text.length).also { backspaceSwipeAnchor = it }
    val (start, end) = backspaceSwipeSelection(text, anchor, steps)
    if (start == selStart && end == selEnd) return
    if (!runCatching { ic.setSelection(start, end) }.getOrDefault(false)) return
    // The mirror no longer knows what precedes the cursor; reseed only where it is.
    before.onStartInput(start, end)
    kbState.suggestions = emptyList()
    updateAutoCapShift()
}

internal fun KeyboardService.onBackspaceSwipeDelete() {
    val ic = currentInputConnection
    if (ic == null) {
        backspaceSwipeAnchor = null
        return
    }
    onBackspaceSwipeDelete(ic)
}

/** Swipe-delete against an explicit connection, so tests can drive it with a fake field. */
internal fun KeyboardService.onBackspaceSwipeDelete(ic: InputConnection) {
    if (backspaceSwipeAnchor == null) return
    backspaceSwipeAnchor = null
    val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull() ?: return
    val selStart = extracted.selectionStart
    val selEnd = extracted.selectionEnd
    // An empty selection is a swipe that slid back to its anchor: it cancels,
    // and there is nothing to delete.
    if (selStart < 0 || selEnd < 0 || selStart == selEnd) return
    // One edit for the whole selection, through the same path onBackspace uses
    // for a selection it did not make — never one delete per character.
    commit(ic, "")
    before.invalidate()
    kbState.suggestions = emptyList()
    updateAutoCapShift()
}

internal fun KeyboardService.onBackspaceSwipeCancel() {
    val ic = currentInputConnection
    if (ic == null) {
        backspaceSwipeAnchor = null
        return
    }
    onBackspaceSwipeCancel(ic)
}

/** Swipe-cancel against an explicit connection, so tests can drive it with a fake field. */
internal fun KeyboardService.onBackspaceSwipeCancel(ic: InputConnection) {
    val anchor = backspaceSwipeAnchor ?: return
    backspaceSwipeAnchor = null
    val extracted = runCatching { ic.getExtractedText(ExtractedTextRequest(), 0) }.getOrNull() ?: return
    val text = extracted.text ?: return
    val at = anchor.coerceIn(0, text.length)
    if (extracted.selectionStart == at && extracted.selectionEnd == at) return
    if (!runCatching { ic.setSelection(at, at) }.getOrDefault(false)) return
    before.onStartInput(at, at)
    kbState.suggestions = emptyList()
    updateAutoCapShift()
}
