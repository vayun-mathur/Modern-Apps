package com.vayunmathur.securemail.ui

/** Watch destinations: detail carries the message id, never selection state. */
sealed interface WearRoute {
    /** Watch inbox metadata list. */
    data object Inbox : WearRoute

    /** Watch metadata detail for a single message identified by [messageId]. */
    data class Message(
        val messageId: String,
    ) : WearRoute
}
