package com.vayunmathur.education.platform


import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.vayunmathur.education.domain.Answer
import com.vayunmathur.education.domain.Band
import com.vayunmathur.education.data.ContentRepository
import com.vayunmathur.education.domain.Exercise
import com.vayunmathur.education.domain.Grades
import com.vayunmathur.education.domain.ModuleType
import com.vayunmathur.education.domain.Question
import com.vayunmathur.education.domain.isCorrect
import com.vayunmathur.education.data.Deadline
import com.vayunmathur.education.data.EducationRepository
import com.vayunmathur.education.data.Learner
import com.vayunmathur.education.data.SkillProgress
import com.vayunmathur.library.util.Achievement
import com.vayunmathur.library.util.AchievementStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

/**
 * The single hub for the Education app: exposes the (immutable) content spine
 * plus the learner's mutable state (progress, streak, deadlines), and owns the
 * quiz-grading, streak, PIN, onboarding and parent-mode logic.
 */
class EducationViewModel(
    application: Application,
    val content: ContentRepository,
    private val repository: EducationRepository,
) : AndroidViewModel(application) {

    /**
     * Serializes every read-modify-write against the repository. Without it,
     * concurrent launches on Dispatchers.IO (e.g. ParentPage firing setName
     * per keystroke while another setter runs, or a quiz commit racing a
     * parent edit) could read the same base row and overwrite each other's
     * changes, silently losing edits, streak/star totals or attempts.
     */
    private val writeMutex = Mutex()

    val learner: StateFlow<Learner?> = repository.learnerFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val progress: StateFlow<Map<String, SkillProgress>> = repository.skillProgressFlow()
        .map { list -> list.associateBy { it.skillId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val deadlines: StateFlow<List<Deadline>> = repository.deadlinesFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // --- Badges / stickers -----------------------------------------------

    private val achievements = EducationAchievements(application)

    /** Emits a newly-unlocked badge for the notification UI (null when none). */
    val newBadge: StateFlow<Achievement?> = achievements.newAchievement

    fun dismissBadge() = achievements.dismissNotification()

    fun badgeStatuses(): Flow<List<AchievementStatus>> = achievements.getAchievementStatuses()

    // --- Band -------------------------------------------------------------

    /** The active band for [learner], honoring a manual override. */
    fun bandOf(learner: Learner?): Band {
        if (learner == null) return Band.SCHOLAR
        learner.bandOverride?.let { name ->
            runCatching { Band.valueOf(name) }.getOrNull()?.let { return it }
        }
        return Grades.bandForGrade(learner.gradeLevel)
    }

    // --- Onboarding + parent edits ---------------------------------------

    fun setName(name: String) = updateLearner { it.copy(name = name.trim()) }
    fun setAvatar(avatar: String) = updateLearner { it.copy(avatar = avatar) }
    fun setGrade(gradeLevel: Int) = updateLearner { it.copy(gradeLevel = gradeLevel) }
    fun setDailyGoal(goal: Int) = updateLearner { it.copy(dailyGoal = goal.coerceAtLeast(1)) }
    fun setBandOverride(band: Band?) = updateLearner { it.copy(bandOverride = band?.name) }
    fun setPin(pin: String) = updateLearner { it.copy(pinHash = hashPin(pin)) }

    /** Verifies a parent PIN against the stored hash. */
    fun verifyPin(pin: String): Boolean {
        val stored = learner.value?.pinHash ?: return false
        return stored == hashPin(pin)
    }

    private inline fun updateLearner(crossinline transform: (Learner) -> Learner) {
        viewModelScope.launch(Dispatchers.IO) {
            writeMutex.withLock {
                val current = repository.getLearner() ?: Learner()
                repository.upsertLearner(transform(current))
            }
        }
    }

    // --- Deadlines (parent mode) -----------------------------------------

    fun deadlineFor(type: ModuleType, moduleId: String): Deadline? =
        deadlines.value.firstOrNull { it.moduleType == type.name && it.moduleId == moduleId }

    fun setDeadline(type: ModuleType, moduleId: String, dueEpochDay: Long, note: String = "") {
        viewModelScope.launch(Dispatchers.IO) {
            // Locked so two rapid sets for the same module cannot both miss
            // the existing row and insert duplicate deadlines.
            writeMutex.withLock {
                val existing = repository.getDeadlineFor(type.name, moduleId)
                val row = existing?.copy(dueEpochDay = dueEpochDay, note = note)
                    ?: Deadline(moduleType = type.name, moduleId = moduleId, dueEpochDay = dueEpochDay, note = note)
                repository.upsertDeadline(row)
            }
        }
    }

    fun removeDeadline(deadline: Deadline) {
        viewModelScope.launch(Dispatchers.IO) { repository.deleteDeadline(deadline) }
    }

    // --- Quiz grading -----------------------------------------------------

    /** Pure grading of an attempt: no side effects (call [commitResult] to persist). */
    fun grade(questions: List<Question>, answers: Map<String, Answer?>): QuizResult {
        val perSkillCorrect = mutableMapOf<String, Int>()
        val perSkillTotal = mutableMapOf<String, Int>()
        var correct = 0
        for (q in questions) {
            val ok = q.isCorrect(answers[q.id])
            if (ok) correct++
            perSkillTotal[q.skillId] = (perSkillTotal[q.skillId] ?: 0) + 1
            if (ok) perSkillCorrect[q.skillId] = (perSkillCorrect[q.skillId] ?: 0) + 1
        }
        val perSkillStars = perSkillTotal.mapValues { (skill, total) ->
            starsFor(perSkillCorrect[skill] ?: 0, total)
        }
        return QuizResult(
            total = questions.size,
            correct = correct,
            stars = starsFor(correct, questions.size),
            perSkillStars = perSkillStars,
        )
    }

    /** Today's local epoch day, the unit every streak/deadline calculation uses. */
    private fun todayEpochDay(): Long =
        Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date.toEpochDays()

    /**
     * The streak as it stands today. The stored [Learner.streakCount] only
     * changes when a result is committed, so after a missed day it still
     * holds the old run; read through [effectiveStreak] it correctly shows
     * as broken (0) until the next activity starts a new one. The stored
     * value is left untouched — [nextStreak] already restarts at 1 then.
     */
    fun currentStreak(learner: Learner?): Int {
        if (learner == null) return 0
        return effectiveStreak(learner.streakCount, learner.lastActivityEpochDay, todayEpochDay())
    }

    /** Persists a graded [result]: best-of star per skill, streak, and total stars. */
    fun commitResult(result: QuizResult) {
        viewModelScope.launch(Dispatchers.IO) {
            writeMutex.withLock {
            val today = todayEpochDay()
            for ((skillId, stars) in result.perSkillStars) {
                val existing = repository.getSkillProgress(skillId)
                repository.upsertSkillProgress(
                    SkillProgress(
                        skillId = skillId,
                        stars = maxOf(existing?.stars ?: 0, stars),
                        attempts = (existing?.attempts ?: 0) + 1,
                        lastPracticedEpochDay = today,
                    )
                )
            }
            // Recompute total stars from the source of truth after the upserts.
            val all = repository.getAllSkillProgress()
            val totalStars = all.sumOf { it.stars }
            val current = repository.getLearner() ?: Learner()
            val newStreak = nextStreak(current.streakCount, current.lastActivityEpochDay, today)
            repository.upsertLearner(
                current.copy(
                    streakCount = newStreak,
                    lastActivityEpochDay = today,
                    totalStars = totalStars,
                )
            )
            awardBadges(result, all, totalStars, newStreak)
            }
        }
    }

    /** Evaluates and unlocks badges after a committed result. */
    private fun awardBadges(result: QuizResult, all: List<SkillProgress>, totalStars: Int, streak: Int) {
        if (totalStars >= 1) achievements.onAchievementUnlocked(EducationAchievements.Ids.FIRST_STAR)
        if (result.stars >= MAX_STARS) achievements.onAchievementUnlocked(EducationAchievements.Ids.PERFECT)
        achievements.onProgressUpdated(EducationAchievements.Ids.STREAK_3, streak)
        achievements.onProgressUpdated(EducationAchievements.Ids.STREAK_7, streak)
        achievements.onProgressUpdated(EducationAchievements.Ids.STARS_10, totalStars)
        achievements.onProgressUpdated(EducationAchievements.Ids.STARS_25, totalStars)
        achievements.onProgressUpdated(
            EducationAchievements.Ids.FIVE_SKILLS,
            all.count { it.stars > 0 },
        )
        val starsBySkill = all.associate { it.skillId to it.stars }
        val masteredACourse = content.courses.any { course ->
            val skills = content.skillIdsOfCourse(course)
            skills.isNotEmpty() && skills.all { (starsBySkill[it] ?: 0) >= 3 }
        }
        if (masteredACourse) achievements.onAchievementUnlocked(EducationAchievements.Ids.COURSE_MASTER)
    }

    /** Star-rating thresholds and pure helpers for streaks, star scoring, and PIN hashing. */
    companion object {
        /** Max stars per exercise (perfect score). */
        const val MAX_STARS = 3

        /** Ratio for a perfect (3-star) rating. */
        const val PERFECT_RATIO = 1.0

        /** Ratio threshold for a 2-star rating. */
        const val TWO_STAR_RATIO = 0.7

        /** Ratio threshold for a 1-star rating. */
        const val ONE_STAR_RATIO = 0.4

        /** Consecutive-day streak update given last activity day and today. */
        fun nextStreak(current: Int, lastEpochDay: Long, today: Long): Int = when {
            // Same day, or a future last day after the clock moved backwards:
            // the run is still alive (as effectiveStreak reads it), so keep it.
            lastEpochDay >= today -> maxOf(current, 1)
            lastEpochDay == today - 1 -> current + 1
            else -> 1
        }

        /**
         * The streak still alive on [today]: a run whose last activity was
         * today or yesterday can still be extended, so it stands; once a
         * whole day has been missed the run is over and reads as 0. A
         * future [lastEpochDay] (clock moved backwards) has missed nothing.
         */
        fun effectiveStreak(current: Int, lastEpochDay: Long, today: Long): Int =
            if (current > 0 && lastEpochDay >= today - 1) current else 0

        /** Maps a correct/total ratio to a 0-3 star (lite mastery) rating. */
        fun starsFor(correct: Int, total: Int): Int {
            if (total == 0) return 0
            val ratio = correct.toDouble() / total
            return when {
                ratio >= PERFECT_RATIO -> MAX_STARS
                ratio >= TWO_STAR_RATIO -> 2
                ratio >= ONE_STAR_RATIO -> 1
                else -> 0
            }
        }

        private fun hashPin(pin: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(pin.toByteArray())
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}

/** Outcome of grading one exercise attempt. */
data class QuizResult(
    val total: Int,
    val correct: Int,
    val stars: Int,
    val perSkillStars: Map<String, Int>,
)

/** Factory that creates [EducationViewModel] with its content and repository dependencies. */
class EducationViewModelFactory(
    private val application: Application,
    private val content: ContentRepository,
    private val repository: EducationRepository,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(EducationViewModel::class.java)) {
            "Unexpected ViewModel class: $modelClass"
        }
        return EducationViewModel(application, content, repository) as T
    }
}
