package com.vayunmathur.education.intents

import com.vayunmathur.education.data.ContentRepository
import com.vayunmathur.education.data.EducationRepository
import com.vayunmathur.library.intents.education.EducationProgressData
import com.vayunmathur.library.util.AssistantIntent
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.serializer
import java.time.LocalDate

/**
 * Assistant tool `education_get_progress`: returns the aggregates-only
 * progress summary built by [EducationProgressSummary] from the local Room
 * progress/deadlines and the bundled content catalog. Reads local state
 * only — no network, no refresh, no content payloads.
 */
class GetProgressIntent : AssistantIntent<Unit, EducationProgressData>(
    Unit.serializer(),
    EducationProgressData.serializer(),
) {
    override suspend fun performCalculation(input: Unit): EducationProgressData = coroutineScope {
        val contentDeferred = async { ContentRepository.loadAsync(this@GetProgressIntent) }
        val repo = EducationRepository.get(this@GetProgressIntent)
        EducationProgressSummary.build(
            learner = repo.getLearner(),
            progress = repo.getAllSkillProgress(),
            content = contentDeferred.await(),
            deadlines = repo.deadlinesFlow().first(),
            todayEpochDay = LocalDate.now().toEpochDay(),
        )
    }
}
