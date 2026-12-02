package com.vayunmathur.library.intents.education

import kotlinx.serialization.Serializable

/**
 * Per-course completion aggregate for [EducationProgressData]. Counts only:
 * no lesson, question, answer or other course content crosses the wire.
 */
@Serializable
data class CourseProgressData(
    val courseId: String,
    /** Course title, truncated provider-side to at most 120 chars. */
    val title: String,
    /** Subject enum name (e.g. MATH). */
    val subject: String,
    val totalSkills: Int,
    val startedSkills: Int,
    val masteredSkills: Int,
    /** Mastered as a percentage of [totalSkills], 0..100. */
    val completionPercent: Int,
)

/** Per-subject completion aggregate; counts only, no content. */
@Serializable
data class SubjectProgressData(
    /** Subject enum name (e.g. MATH). */
    val subject: String,
    val totalSkills: Int,
    val startedSkills: Int,
    val masteredSkills: Int,
    /** Mastered as a percentage of [totalSkills], 0..100. */
    val completionPercent: Int,
)

/** One upcoming deadline: a resolved module title and its due day only. */
@Serializable
data class UpcomingDeadlineData(
    /** Module title, truncated provider-side to at most 120 chars. */
    val title: String,
    /** Module kind name (COURSE, UNIT or LESSON). */
    val moduleType: String,
    val dueEpochDay: Long,
)

/**
 * Education progress summary returned by the Education app's
 * `GetProgressIntent` to OpenAssistant's `education_get_progress` tool.
 *
 * Aggregates only by design: per-course/per-subject skill counts, streak and
 * star totals, and at most five upcoming deadlines. No lesson or question
 * content, no per-answer history and no deadline notes are included.
 */
@Serializable
data class EducationProgressData(
    /** Learner's first name only, truncated provider-side to at most 40 chars. */
    val learnerFirstName: String? = null,
    /** Band enum name (K2, ELEMENTARY or SCHOLAR), or null without a learner. */
    val band: String? = null,
    val streakDays: Int = 0,
    val totalStars: Int = 0,
    val totalSkills: Int = 0,
    val skillsStarted: Int = 0,
    val skillsMastered: Int = 0,
    val courses: List<CourseProgressData> = emptyList(),
    val subjects: List<SubjectProgressData> = emptyList(),
    val upcomingDeadlines: List<UpcomingDeadlineData> = emptyList(),
)
