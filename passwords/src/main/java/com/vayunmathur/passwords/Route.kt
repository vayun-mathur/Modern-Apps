package com.vayunmathur.passwords

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

/** Contract for route. */
@Serializable
sealed interface Route : NavKey {
    /** Startup placeholder shown while the unlocked vault loads its initial rows. */
    @Serializable
    data object Loading : Route

    /** Singleton holding menu state and operations. */
    @Serializable
    data object Menu : Route

    /** Immutable value describing password page; carries id. */
    @Serializable
    data class PasswordPage(val id: Long) : Route

    /** Immutable value describing password edit page; carries id. */
    @Serializable
    data class PasswordEditPage(val id: Long) : Route

    /** Immutable value describing passkey page; carries id. */
    @Serializable
    data class PasskeyPage(val id: Long) : Route

    /** Singleton holding settings state and operations. */
    // SCREENSHOT COVERAGE EXCEPTION: Settings: settings page reads the ViewModel's
    // import flows and the DataStore-backed KDBX sync section; no stateless slice.
    @Serializable
    data object Settings : Route

    /** Vault-password prompt for KDBX sync. */
    @Serializable
    data object VaultPasswordDialog : Route

    /** Quarantine-resolve confirmation for KDBX sync. */
    @Serializable
    data class ResolveQuarantineDialog(val reason: String) : Route

    /** Password picker that links a passkey to a vault entry. */
    @Serializable
    data class PasskeyLinkDialog(val passkeyId: Long) : Route
}
