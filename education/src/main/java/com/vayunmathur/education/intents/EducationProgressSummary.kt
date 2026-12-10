package com.vayunmathur.education.intents

import com.vayunmathur.education.data.ContentRepository
import com.vayunmathur.education.data.Deadline
import com.vayunmathur.education.data.Learner
import com.vayunmathur.education.data.SkillProgress
import com.vayunmathur.education.domain.Band
import com.vayunmathur.education.domain.Grades
import com.vayunmathur.education.domain.ModuleType
import com.vayunmathur.education.platform.EducationViewModel
import com.vayunmathur.library.intents.education.CourseProgressData
import com.vayunmathur.library.intents.education.EducationProgressData
import com.vayunmathur.library.intents.education.SubjectProgressData
import com.vayunmathur.library.intents.education.UpcomingDeadlineData

/**
 * Validated contract for the `education_get_progress` assistant tool: builds
 * the aggregates-only [EducationProgressData] from local learner state.
 *
 * Validation/clamping happens here, provider-side: counts are non-negative,
 * stars are coerced to 0..3, percentages to 0..100, only upcoming deadlines
 * are kept (sorted, at most [MAX_DEADLINES]), every title is truncated to
 * [MAX_TITLE_CHARS], and the learner is reduced to a first name. No lesson,
 * question, answer or deadline-note content is ever copied into the result;
 * progress rows for skills no longer in the content catalog are ignored.
 */
object EducationProgressSummary {
    const val MAX_DEADLINES = 5
    const val MAX_TITLE_CHARS = 120
    const val MAX_FIRST_NAME_CHARS = 40
    const val MAX_COURSES = 20

    private const val MAX_STARS = 3

    fun build(
        learner: Learner?,
        progress: List<SkillProgress>,
        content: ContentRepository,
        deadlines: List<Deadline>,
        todayEpochDay: Long,
    ): EducationProgressData {
        val bySkill = progress.associateBy { it.skillId }

        fun started(skillIds: Collection<String>): Int =
            skillIds.count { id -> bySkill[id]?.let { it.stars > 0 || it.attempts > 0 } == true }

        fun mastered(skillIds: Collection<String>): Int =
            skillIds.count { id -> (bySkill[id]?.stars ?: 0).coerceIn(0, MAX_STARS) >= MAX_STARS }

        fun percent(masteredCount: Int, total: Int): Int =
            if (total <= 0) 0 else (masteredCount * 100 / total).coerceIn(0, 100)

        val courseSkills = content.courses.map { it to content.skillIdsOfCourse(it) }
        val courses = courseSkills
            .sortedWith(compareBy({ it.first.subject.name }, { it.first.title }))
            .take(MAX_COURSES)
            .map { (course, skillIds) ->
                val masteredCount = mastered(skillIds)
                CourseProgressData(
                    courseId = course.id,
                    title = course.title.take(MAX_TITLE_CHARS),
                    subject = course.subject.name,
                    totalSkills = skillIds.size,
                    startedSkills = started(skillIds),
                    masteredSkills = masteredCount,
                    completionPercent = percent(masteredCount, skillIds.size),
                )
            }

        val subjects = courseSkills
            .groupBy({ it.first.subject }, { it.second })
            .entries
            .sortedBy { it.key.name }
            .map { (subject, perCourse) ->
                val skillIds = perCourse.flatten().distinct()
                val masteredCount = mastered(skillIds)
                SubjectProgressData(
                    subject = subject.name,
                    totalSkills = skillIds.size,
                    startedSkills = started(skillIds),
                    masteredSkills = masteredCount,
                    completionPercent = percent(masteredCount, skillIds.size),
                )
            }

        val allSkillIds = courseSkills.flatMap { it.second }.distinct()
        val upcoming = deadlines
            .filter { it.dueEpochDay >= todayEpochDay }
            .sortedWith(compareBy({ it.dueEpochDay }, { it.moduleId }))
            .take(MAX_DEADLINES)
            .map { deadline ->
                val type = runCatching { ModuleType.valueOf(deadline.moduleType) }.getOrNull()
                val title = type?.let { content.moduleTitle(it, deadline.moduleId) }
                    ?.takeIf { it.isNotBlank() } ?: deadline.moduleId
                UpcomingDeadlineData(
                    title = title.take(MAX_TITLE_CHARS),
                    moduleType = deadline.moduleType,
                    dueEpochDay = deadline.dueEpochDay,
                )
            }

        return EducationProgressData(
            learnerFirstName = learner?.name
                ?.trim()?.split(Regex("\\s+"))?.firstOrNull()
                ?.take(MAX_FIRST_NAME_CHARS)?.takeIf { it.isNotBlank() },
            band = learner?.let { bandOf(it).name },
            streakDays = when {
                learner == null -> 0
                learner.lastActivityEpochDay > 0L -> EducationViewModel.effectiveStreak(
                    learner.streakCount,
                    learner.lastActivityEpochDay,
                    todayEpochDay,
                )
                else -> learner.streakCount.coerceAtLeast(0)
            },
            totalStars = (learner?.totalStars ?: 0).coerceAtLeast(0),
            totalSkills = allSkillIds.size,
            skillsStarted = started(allSkillIds),
            skillsMastered = mastered(allSkillIds),
            courses = courses,
            subjects = subjects,
            upcomingDeadlines = upcoming,
        )
    }

    private fun bandOf(learner: Learner): Band {
        learner.bandOverride?.let { name ->
            runCatching { Band.valueOf(name) }.getOrNull()?.let { return it }
        }
        return Grades.bandForGrade(learner.gradeLevel)
    }
}
