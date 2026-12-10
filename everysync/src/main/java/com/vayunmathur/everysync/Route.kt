package com.vayunmathur.everysync

import com.vayunmathur.library.util.NavKey
import kotlinx.serialization.Serializable

@Serializable
/** Navigation destinations for EverySync. */
sealed interface Route : NavKey {
    /** Startup loading destination shown until the accounts store emits its first snapshot. */
    @Serializable data object Loading : Route
    /** Destination showing configured sync accounts. */
    @Serializable data object Accounts : Route
    /** Destination for adding a new sync account. */
    @Serializable data object AddAccount : Route
    /** Destination showing one account's sync detail by name. */
    @Serializable data class AccountDetail(val accountName: String) : Route
    /** Destination showing EverySync settings. */
    @Serializable data object Settings : Route

    /**
     * Restore-snapshot confirmation dialog for one snapshot. The snapshot
     * identity travels in the arguments (never as pending-target state in
     * the account screen that asked), so Back, process death and
     * screenshots all see which snapshot is being restored.
     */
    @Serializable
    data class RestoreSnapshotDialog(
        val vaultId: String,
        val dataType: String,
        val dayEpochMs: Long,
        val recordCount: Int,
        val blobCount: Int = 0,
        val takenAtMs: Long = 0L,
    ) : Route
}
