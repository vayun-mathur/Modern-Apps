package com.vayunmathur.communicate.ui

import com.vayunmathur.communicate.Route
import com.vayunmathur.communicate.ui.googlevoice.GoogleVoiceSignInScreen
import com.vayunmathur.communicate.ui.rcs.RcsRegistrationScreen
import com.vayunmathur.communicate.ui.signal.SignalRegistrationCaptchaScreen
import com.vayunmathur.communicate.ui.signal.SignalRegistrationCodeScreen
import com.vayunmathur.communicate.ui.signal.SignalRegistrationDoneScreen
import com.vayunmathur.communicate.ui.signal.SignalRegistrationNumberScreen
import com.vayunmathur.communicate.ui.whatsapp.WhatsAppRegistrationCodeScreen
import com.vayunmathur.communicate.ui.whatsapp.WhatsAppRegistrationDoneScreen
import com.vayunmathur.communicate.ui.whatsapp.WhatsAppRegistrationNumberScreen
import com.vayunmathur.communicate.ui.whatsapp.WhatsAppRegistrationPinScreen
import com.vayunmathur.library.util.EntryProviderScope
import com.vayunmathur.library.util.ListDetailPage
import com.vayunmathur.library.util.NavBackStack

/**
 * Replaces the WhatsApp registration steps on the stack with Done.
 *
 * Done is the terminal step: leaving it must exit registration (as the
 * single-screen flow's Done/Back buttons did), not step back into the
 * code/PIN steps for an already-registered number.
 */
internal fun NavBackStack<Route>.showWhatsAppRegistrationDone(cc: String, number: String) {
    while (backStack.lastOrNull() is Route.WhatsAppRegistration) pop()
    add(Route.WhatsAppRegistration.Done(cc, number))
}

/** Replaces the Signal registration steps on the stack with Done; see [showWhatsAppRegistrationDone]. */
internal fun NavBackStack<Route>.showSignalRegistrationDone(cc: String, number: String) {
    while (backStack.lastOrNull() is Route.SignalRegistration) pop()
    add(Route.SignalRegistration.Done(cc, number))
}

fun EntryProviderScope<Route>.registrationEntries(backStack: NavBackStack<Route>) {
    entry<Route.GoogleVoiceSignIn>(metadata = ListDetailPage()) {
        GoogleVoiceSignInScreen(
            onBack = { backStack.pop() },
            onSignedIn = { backStack.pop() },
        )
    }
    entry<Route.WhatsAppRegistration.Number>(metadata = ListDetailPage()) {
        WhatsAppRegistrationNumberScreen(
            onBack = { backStack.pop() },
            onCodeRequested = { cc, number ->
                backStack.add(Route.WhatsAppRegistration.Code(cc, number))
            },
        )
    }
    entry<Route.WhatsAppRegistration.Code>(metadata = ListDetailPage()) { route ->
        WhatsAppRegistrationCodeScreen(
            cc = route.cc,
            number = route.number,
            onBack = { backStack.pop() },
            onPinRequired = { cc, number ->
                backStack.add(Route.WhatsAppRegistration.Pin(cc, number))
            },
            onVerified = { cc, number -> backStack.showWhatsAppRegistrationDone(cc, number) },
        )
    }
    entry<Route.WhatsAppRegistration.Pin>(metadata = ListDetailPage()) { route ->
        WhatsAppRegistrationPinScreen(
            cc = route.cc,
            number = route.number,
            onBack = { backStack.pop() },
            onVerified = { cc, number -> backStack.showWhatsAppRegistrationDone(cc, number) },
        )
    }
    entry<Route.WhatsAppRegistration.Done>(metadata = ListDetailPage()) {
        WhatsAppRegistrationDoneScreen(
            onBack = { backStack.pop() },
            onRegistered = { backStack.pop() },
        )
    }
    entry<Route.WhatsAppBackupImport>(metadata = ListDetailPage()) {
        com.vayunmathur.communicate.ui.whatsapp.WhatsAppBackupImportScreen(
            onBack = { backStack.pop() },
        )
    }
    entry<Route.SignalRegistration.Number>(metadata = ListDetailPage()) {
        SignalRegistrationNumberScreen(
            onBack = { backStack.pop() },
            onCaptchaRequired = { cc, number, transport ->
                backStack.add(Route.SignalRegistration.Captcha(cc, number, transport))
            },
            onCodeRequested = { cc, number ->
                backStack.add(Route.SignalRegistration.Code(cc, number))
            },
        )
    }
    entry<Route.SignalRegistration.Captcha>(metadata = ListDetailPage()) { route ->
        SignalRegistrationCaptchaScreen(
            cc = route.cc,
            number = route.number,
            transport = route.transport,
            onBack = { backStack.pop() },
            // Replace (not push) the captcha, so Code's Back/Change-number
            // lands on Number as the single-screen flow's buttons did.
            onCodeRequested = { cc, number ->
                backStack.setLast(Route.SignalRegistration.Code(cc, number))
            },
            onCaptchaRejected = { backStack.pop() },
        )
    }
    entry<Route.SignalRegistration.Code>(metadata = ListDetailPage()) { route ->
        SignalRegistrationCodeScreen(
            cc = route.cc,
            number = route.number,
            onBack = { backStack.pop() },
            onVerified = { cc, number -> backStack.showSignalRegistrationDone(cc, number) },
        )
    }
    entry<Route.SignalRegistration.Done>(metadata = ListDetailPage()) {
        SignalRegistrationDoneScreen(
            onBack = { backStack.pop() },
            onRegistered = { backStack.pop() },
        )
    }
    entry<Route.RcsStatus>(metadata = ListDetailPage()) {
        RcsRegistrationScreen(
            onBack = { backStack.pop() },
        )
    }
}

fun EntryProviderScope<Route>.rcsConversationEntries(backStack: NavBackStack<Route>) {
    entry<Route.RcsVerify>(metadata = ListDetailPage()) { route ->
        com.vayunmathur.communicate.ui.rcs.RcsVerifyScreen(
            peerE164 = route.peerE164,
            onBack = { backStack.pop() },
        )
    }
    entry<Route.RcsGroupMembers>(metadata = ListDetailPage()) { route ->
        com.vayunmathur.communicate.ui.rcs.RcsGroupMembersScreen(
            conversationId = route.conversationId,
            onBack = { backStack.pop() },
        )
    }
}
