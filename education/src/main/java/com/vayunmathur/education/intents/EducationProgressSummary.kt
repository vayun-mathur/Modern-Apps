package com.vayunmathur.education.intents

import com.vayunmathur.education.data.ContentRepository
import com.vayunmathur.education.data.Deadline
import com.vayunmathur.education.data.Learner
import com.vayunmathur.education.data.SkillProgress
import com.vayunmathur.education.domain.Band
import com.vayunmathur.education.domain.Course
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
    private const val PERCENT_SCALE = 100

    fun build(
        learner: Learner?,
        progress: List<SkillProgress>,
        content: ContentRepository,
        deadlines: List<Deadline>,
        todayEpochDay: Long,
    ): EducationProgressData {
        val bySkill = progress.associateBy { it.skillId }
        val courseSkills = content.courses.map { it to content.skillIdsOfCourse(it) }
        val allSkillIds = courseSkills.flatMap { it.second }.distinct()

        return EducationProgressData(
            learnerFirstName = extractFirstName(learner?.name),
            band = learner?.let { bandOf(it).name },
            streakDays = resolveStreakDays(learner, todayEpochDay),
            totalStars = (learner?.totalStars ?: 0).coerceAtLeast(0),
            totalSkills = allSkillIds.size,
            skillsStarted = startedCount(allSkillIds, bySkill),
            skillsMastered = masteredCount(allSkillIds, bySkill),
            courses = buildCourseProgress(courseSkills, bySkill),
            subjects = buildSubjectProgress(courseSkills, bySkill),
            upcomingDeadlines = buildUpcomingDeadlines(deadlines, content, todayEpochDay),
        )
    }

    private fun extractFirstName(name: String?): String? =
        name
            ?.trim()
            ?.split(Regex("\\s+"))
            ?.firstOrNull()
            ?.take(MAX_FIRST_NAME_CHARS)
            ?.takeIf { it.isNotBlank() }

    private fun resolveStreakDays(
        learner: Learner?,
        todayEpochDay: Long,
    ): Int =
        when {
            learner == null -> 0
            learner.lastActivityEpochDay > 0L ->
                EducationViewModel.effectiveStreak(
                    learner.streakCount,
                    learner.lastActivityEpochDay,
                    todayEpochDay,
                )
            else -> learner.streakCount.coerceAtLeast(0)
        }

    private fun buildCourseProgress(
        courseSkills: List<Pair<Course, List<String>>>,
        bySkill: Map<String, SkillProgress>,
    ): List<CourseProgressData> =
        courseSkills
            .sortedWith(compareBy({ it.first.subject.name }, { it.first.title }))
            .take(MAX_COURSES)
            .map { (course, skillIds) ->
                val mastered = masteredCount(skillIds, bySkill)
                CourseProgressData(
                    courseId = course.id,
                    title = course.title.take(MAX_TITLE_CHARS),
                    subject = course.subject.name,
                    totalSkills = skillIds.size,
                    startedSkills = startedCount(skillIds, bySkill),
                    masteredSkills = mastered,
                    completionPercent = completionPercent(mastered, skillIds.size),
                )
            }

    private fun buildSubjectProgress(
        courseSkills: List<Pair<Course, List<String>>>,
        bySkill: Map<String, SkillProgress>,
    ): List<SubjectProgressData> =
        courseSkills
            .groupBy({ it.first.subject }, { it.second })
            .entries
            .sortedBy { it.key.name }
            .map { (subject, perCourse) ->
                val skillIds = perCourse.flatten().distinct()
                val mastered = masteredCount(skillIds, bySkill)
                SubjectProgressData(
                    subject = subject.name,
                    totalSkills = skillIds.size,
                    startedSkills = startedCount(skillIds, bySkill),
                    masteredSkills = mastered,
                    completionPercent = completionPercent(mastered, skillIds.size),
                )
            }

    private fun buildUpcomingDeadlines(
        deadlines: List<Deadline>,
        content: ContentRepository,
        todayEpochDay: Long,
    ): List<UpcomingDeadlineData> =
        deadlines
            .filter { it.dueEpochDay >= todayEpochDay }
            .sortedWith(compareBy({ it.dueEpochDay }, { it.moduleId }))
            .take(MAX_DEADLINES)
            .map { deadline ->
                val type = runCatching { ModuleType.valueOf(deadline.moduleType) }.getOrNull()
                val title =
                    type
                        ?.let { content.moduleTitle(it, deadline.moduleId) }
                        ?.takeIf { it.isNotBlank() } ?: deadline.moduleId
                UpcomingDeadlineData(
                    title = title.take(MAX_TITLE_CHARS),
                    moduleType = deadline.moduleType,
                    dueEpochDay = deadline.dueEpochDay,
                )
            }

    private fun startedCount(
        skillIds: Collection<String>,
        bySkill: Map<String, SkillProgress>,
    ): Int = skillIds.count { id -> bySkill[id]?.let { it.stars > 0 || it.attempts > 0 } == true }

    private fun masteredCount(
        skillIds: Collection<String>,
        bySkill: Map<String, SkillProgress>,
    ): Int = skillIds.count { id -> (bySkill[id]?.stars ?: 0).coerceIn(0, MAX_STARS) >= MAX_STARS }

    private fun completionPercent(
        masteredCount: Int,
        total: Int,
    ): Int = if (total <= 0) 0 else (masteredCount * PERCENT_SCALE / total).coerceIn(0, PERCENT_SCALE)

    private fun bandOf(learner: Learner): Band {
        learner.bandOverride?.let { name ->
            runCatching { Band.valueOf(name) }.getOrNull()?.let { return it }
        }
        return Grades.bandForGrade(learner.gradeLevel)
    }
}
