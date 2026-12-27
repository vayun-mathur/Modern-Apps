package com.vayunmathur.games.kart.platform

import com.vayunmathur.games.kart.data.CupRecord
import com.vayunmathur.games.kart.data.CupTrophy
import com.vayunmathur.games.kart.data.GameMode
import com.vayunmathur.games.kart.data.KartProgress
import com.vayunmathur.games.kart.data.KartTrack
import com.vayunmathur.games.kart.domain.KartRules

internal data class SeriesOutcomeSummary(
    val results: RacePhase.Results,
    val updatedSeriesPoints: Map<String, Int>,
    val isSeriesEnd: Boolean,
    val cupAward: CupRecord?,
)

/** Pure result & championship scoring builder shared by [KartViewModel.finishRace]. */
internal object KartSeriesScoring {
    @Suppress("LongParameterList")
    fun buildResults(
        outcome: RaceFinishOutcome,
        progress: KartProgress,
        activeTrack: KartTrack,
        localPlayerId: String?,
        previousSeriesPoints: Map<String, Int>,
        seriesRaceIndex: Int,
        seriesRaceCount: Int,
    ): SeriesOutcomeSummary {
        val mode = progress.gameMode
        val racePts = computeRacePoints(mode, outcome.order)
        val updatedPoints =
            if (racePts.isNotEmpty()) {
                KartRules.accumulatePoints(
                    previousSeriesPoints,
                    racePts,
                )
            } else {
                previousSeriesPoints
            }
        val isSeriesEnd = seriesRaceIndex + 1 >= seriesRaceCount
        val finalOrder =
            if (isSeriesEnd && updatedPoints.isNotEmpty()) {
                KartRules.rankByPoints(updatedPoints, outcome.order)
            } else {
                outcome.order
            }
        val cupAward = computeCupAward(mode, isSeriesEnd, localPlayerId, finalOrder, updatedPoints, seriesRaceCount)
        val isNewRecord = isNewTimeTrialRecord(mode, progress, activeTrack.id, outcome.totalRaceMs)
        val results =
            RacePhase.Results(
                winner = if (isSeriesEnd) finalOrder.firstOrNull() ?: outcome.winner else outcome.winner,
                order = finalOrder,
                names = outcome.names,
                gameMode = mode,
                racePoints = racePts,
                cumulativePoints = updatedPoints,
                seriesRaceIndex = seriesRaceIndex,
                seriesRaceCount = seriesRaceCount,
                canAdvanceSeries = !isSeriesEnd,
                awardedTrophy = cupAward?.trophy ?: CupTrophy.NONE,
                awardedStars = cupAward?.stars ?: 0,
                totalRaceMs = outcome.totalRaceMs,
                bestLapMs = outcome.bestLapMs,
                isNewRecord = isNewRecord,
                battleScores = outcome.battleScores,
            )
        return SeriesOutcomeSummary(results, updatedPoints, isSeriesEnd, cupAward)
    }

    private fun computeRacePoints(
        mode: GameMode,
        order: List<String>,
    ): Map<String, Int> =
        if (mode == GameMode.GRAND_PRIX || mode == GameMode.VS_RACE) {
            KartRules.scoreRaceOrder(order)
        } else {
            emptyMap()
        }

    @Suppress("LongParameterList")
    private fun computeCupAward(
        mode: GameMode,
        isSeriesEnd: Boolean,
        localPlayerId: String?,
        finalOrder: List<String>,
        updatedPoints: Map<String, Int>,
        seriesRaceCount: Int,
    ): CupRecord? {
        if (mode != GameMode.GRAND_PRIX || !isSeriesEnd || localPlayerId == null) return null
        val rank = (finalOrder.indexOf(localPlayerId) + 1).coerceAtLeast(1)
        return KartRules.evaluateCupAward(rank, updatedPoints[localPlayerId] ?: 0, seriesRaceCount)
    }

    private fun isNewTimeTrialRecord(
        mode: GameMode,
        progress: KartProgress,
        trackId: Int,
        totalRaceMs: Long,
    ): Boolean {
        if (mode != GameMode.TIME_TRIALS || totalRaceMs <= 0L) return false
        val prevTotal = progress.timeTrialRecord(trackId).bestTotalMs
        return prevTotal == 0L || totalRaceMs < prevTotal
    }
}
