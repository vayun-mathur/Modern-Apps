package com.vayunmathur.games.kart.platform

import android.app.Application
import com.vayunmathur.e2ee.PqcIdentity
import com.vayunmathur.games.kart.domain.LanSanitizer
import com.vayunmathur.library.log.Log
import com.vayunmathur.sdk.controller.ControllerKeys
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.security.GeneralSecurityException

private const val TAG = "KartIdentityLoader"
private const val TRACKS_PER_CUP = 4
private const val CELEBRATE_RUMBLE_MS = 250

/** Pure startup helpers for PQC identity loading, secret unsealing, and achievements JSON. */
internal object KartIdentityLoader {
    suspend fun loadPqcIdentity(pairingStore: KartPairingStore): PqcIdentity? =
        try {
            PqcIdentity.loadOrCreate(pairingStore, prefix = "kartTv")
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.error(TAG, "Could not load PQC identity", e)
            null
        } catch (e: GeneralSecurityException) {
            Log.error(TAG, "PQC identity security failure", e)
            null
        } catch (e: IllegalStateException) {
            Log.error(TAG, "PQC identity initialization failed", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "Invalid persisted PQC identity", e)
            null
        } catch (e: LinkageError) {
            Log.error(TAG, "Native PQC library unavailable", e)
            null
        }

    fun unsealSessionSecret(
        identity: PqcIdentity?,
        sealed: ByteArray,
    ): ByteArray? {
        if (sealed.isEmpty() || sealed.size > LanSanitizer.MAX_SEALED_SECRET_BYTES) return null
        val pqc = identity ?: return null
        return try {
            pqc.decrypt(sealed).takeIf { it.size == ControllerKeys.SECRET_BYTES }
        } catch (e: GeneralSecurityException) {
            Log.error(TAG, "Failed unsealing session secret", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.error(TAG, "Malformed sealed session secret", e)
            null
        } catch (e: IllegalStateException) {
            Log.error(TAG, "Session secret unsealing unavailable", e)
            null
        }
    }

    /** Snapshot validated grid seats & display names at countdown end. */
    fun snapshotGrid(
        lobby: com.vayunmathur.sdk.controller.LobbyState,
        localSeat: String,
        fallbackDriver: String,
    ): Pair<List<String>, Map<String, String>> {
        val validSlots =
            lobby.slots
                .filter { slot -> !slot.remote || LanSanitizer.isValidRemoteSeatId(slot.playerId) }
                .distinctBy { it.playerId }
        val playerIds = validSlots.map { it.playerId }
        val seats =
            (if (localSeat in playerIds) playerIds else listOf(localSeat) + playerIds)
                .take(com.vayunmathur.sdk.controller.ControllerContract.MAX_PLAYERS)
        val names =
            validSlots.filter { it.playerId in seats }.associate { slot ->
                slot.playerId to LanSanitizer.sanitizeDisplayName(slot.displayName, fallback = fallbackDriver)
            }
        return seats to names
    }

    fun celebrate(
        host: KartHost,
        order: List<String>,
        locals: Set<String>,
    ) {
        for (id in order) {
            if (id in locals || id.startsWith("ai-")) continue
            host.host?.rumble(
                id,
                com.vayunmathur.sdk.controller
                    .RumbleFeedback(durationMs = 250, highFreq = 1f),
            )
        }
    }

    fun resolveActiveTrack(
        progress: com.vayunmathur.games.kart.data.KartProgress,
        seriesCupId: Int,
        seriesRaceIndex: Int,
    ): com.vayunmathur.games.kart.data.KartTrack =
        when (progress.gameMode) {
            com.vayunmathur.games.kart.data.GameMode.GRAND_PRIX ->
                com.vayunmathur.games.kart.domain.KartRules
                    .trackAt(seriesCupId, seriesRaceIndex)
            com.vayunmathur.games.kart.data.GameMode.VS_RACE ->
                com.vayunmathur.games.kart.domain.KartRules.trackAt(
                    progress.currentCup,
                    (progress.selectedTrack + seriesRaceIndex) % TRACKS_PER_CUP,
                )
            com.vayunmathur.games.kart.data.GameMode.BALLOON_BATTLE,
            com.vayunmathur.games.kart.data.GameMode.COIN_RUNNERS,
            ->
                com.vayunmathur.games.kart.domain.KartRules
                    .arenaAt(progress.selectedArena)
            com.vayunmathur.games.kart.data.GameMode.TIME_TRIALS ->
                com.vayunmathur.games.kart.domain.KartRules
                    .trackAt(progress.currentCup, progress.selectedTrack)
        }

    fun loadAchievementsJson(application: Application): String =
        try {
            application.assets
                .open("achievements.json")
                .bufferedReader()
                .use { it.readText() }
        } catch (e: IOException) {
            Log.error(TAG, "Could not read achievements.json asset", e)
            "[]"
        }
}
