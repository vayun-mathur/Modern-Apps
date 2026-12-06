package com.vayunmathur.securemail.ui

/** Watch destinations: detail carries the message id, never selection state. */
sealed interface WearRoute {
    data object Inbox : WearRoute

    data class Message(
        val messageId: String,
    ) : WearRoute
}
