
package com.vayunmathur.wallet

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

@Serializable
/** Navigation destinations for the wallet app. */
sealed interface Route : NavKey {
    @Serializable
    /** Startup placeholder shown while initial passes load from Room. */
    data object Loading : Route

    @Serializable
    /** Stored pass list. */
    data object PassList : Route

    @Serializable
    /** One pass, by stored pass id. */
    data class PassDetail(
        val passId: String,
    ) : Route

    @Serializable
    /** Delete confirmation for one pass. */
    data class DeletePass(
        val passId: String,
    ) : Route
}
