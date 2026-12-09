package com.vayunmathur.email.platform

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.email.Route

/** Holds a pending navigation route delivered by an external intent. */
object IntentState {
    var navigationRoute by mutableStateOf<Route?>(null)
}

/** Parsed watch open-on-phone entity id (`accountEmail|folderName|uid`). */
internal data class WearOpenTarget(
    val accountEmail: String,
    val folderName: String,
    val uid: Long,
)

/** Parse a watch `wear_open_id` payload (`accountEmail|folderName|uid`); null if malformed. */
internal fun parseWearOpenId(entityId: String): WearOpenTarget? {
    val firstSep = entityId.indexOf('|')
    val lastSep = entityId.lastIndexOf('|')
    if (firstSep <= 0 || lastSep <= firstSep + 1 || lastSep >= entityId.lastIndex) return null
    val accountEmail = entityId.substring(0, firstSep)
    val folderName = entityId.substring(firstSep + 1, lastSep)
    val uid = entityId.substring(lastSep + 1).toLongOrNull() ?: return null
    if (accountEmail.isBlank() || folderName.isBlank()) return null
    return WearOpenTarget(accountEmail, folderName, uid)
}
