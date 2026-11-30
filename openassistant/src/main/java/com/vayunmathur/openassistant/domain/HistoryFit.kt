package com.vayunmathur.openassistant.domain

/**
 * [history] plus [current], with the oldest history dropped until [fits] accepts it.
 *
 * The current turn is never dropped; null when even it alone does not fit. The kept history
 * starts on a user turn. [fits] must be monotone (fewer turns never fit worse), which lets
 * this binary-search the cut instead of measuring once per dropped turn.
 */
fun <T> fitConversation(
    history: List<T>,
    current: T,
    isUserTurn: (T) -> Boolean,
    fits: (List<T>) -> Boolean,
): List<T>? {
    if (fits(history + current)) return history + current
    if (!fits(listOf(current))) return null
    var low = 1
    var high = history.size
    while (low < high) {
        val mid = (low + high) / 2
        if (fits(history.drop(mid) + current)) high = mid else low = mid + 1
    }
    return history.drop(low).dropWhile { !isUserTurn(it) } + current
}

/**
 * [stored] turns with the just-sent echo removed, ready to precede the current turn.
 *
 * The echo is named by its row [echoId] when supplied: text matching picks the last
 * matching user row, which is the wrong row when a later send is already stored (it
 * waits in the queue while this turn runs), so that later turn leaked ahead of its own
 * answer and then repeated as the next turn's current. User rows after the echo are
 * queued sends and stay out; non-user rows after it (a prior queued turn's reply, a
 * host confirmation) are real history and stay. Without a usable id, falls back to
 * dropping the last user row whose text is [echoText].
 */
fun <T> historyForCurrentTurn(
    stored: List<T>,
    echoId: Long,
    echoText: String,
    idOf: (T) -> Long,
    isUser: (T) -> Boolean,
    textOf: (T) -> String,
): List<T> =
    if (echoId > 0 && stored.any { idOf(it) == echoId }) {
        stored.filter { idOf(it) != echoId && !(isUser(it) && idOf(it) > echoId) }
    } else {
        val echoIndex = stored.indexOfLast { isUser(it) && textOf(it) == echoText }
        stored.filterIndexed { index, _ -> index != echoIndex }
    }
