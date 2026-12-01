package com.vayunmathur.communicate.ui

import com.vayunmathur.communicate.Route
import com.vayunmathur.communicate.ui.googlevoice.GoogleVoiceSignInScreen
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.NavBackStack

/**
 * Release variant: only the Google Voice sign-in entry is registered.
 * The WhatsApp, Signal, and RCS registration routes exist in the shared
 * [Route] type but are never pushed in release (their accounts-screen
 * actions are gated by the release `Feature` objects, which are off),
 * and their screens are not compiled into this variant.
 */
fun EntryProviderScope<Route>.registrationEntries(backStack: NavBackStack<Route>) {
    entry<Route.GoogleVoiceSignIn>(metadata = ListDetailPage()) {
        GoogleVoiceSignInScreen(
            onBack = { backStack.pop() },
            onSignedIn = { backStack.pop() },
        )
    }
}

/** Release variant: no RCS conversation entries (the RCS line is dev-only). */
fun EntryProviderScope<Route>.rcsConversationEntries(backStack: NavBackStack<Route>) = Unit
