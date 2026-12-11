package com.vayunmathur.globalesim.data

import android.content.Context
import kotlinx.coroutines.flow.Flow

/**
 * Anonymous account id store backed by [GlobalEsimPrefs]. The id is a
 * client-minted UUIDv4 — no email, no PII — minted locally on first use. It is
 * the account's only credential; the app shows it as the "SIM ID" for claiming
 * on another phone.
 */
class AnonymousIdStore(
    context: Context,
) {
    private val prefs = GlobalEsimPrefs(context)

    val accountId: Flow<String?> = prefs.accountId

    /** Returns the existing id, or mints + persists a new UUIDv4. */
    suspend fun getOrCreate(): String = prefs.getOrCreateAccountId()

    /** Replaces the id with a SIM ID claimed from another phone. */
    suspend fun replace(newId: String) = prefs.replaceAccountId(newId)
}
