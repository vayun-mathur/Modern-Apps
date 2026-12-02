package com.vayunmathur.library.intents.education

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Round-trip + aggregates-only field pin for the education progress DTOs. */
class EducationProgressDtoTest {

    @Test fun roundTrips() {
        val original = EducationProgressData(
            learnerFirstName = "Ada",
            band = "ELEMENTARY",
            streakDays = 5,
            totalStars = 7,
            totalSkills = 3,
            skillsStarted = 3,
            skillsMastered = 1,
            courses = listOf(CourseProgressData("c-math", "Math", "MATH", 2, 2, 1, 50)),
            subjects = listOf(SubjectProgressData("MATH", 2, 2, 1, 50)),
            upcomingDeadlines = listOf(UpcomingDeadlineData("Math", "COURSE", 20_000L)),
        )
        val encoded = Json.encodeToString(EducationProgressData.serializer(), original)
        assertEquals(original, Json.decodeFromString(EducationProgressData.serializer(), encoded))
        // Aggregates only: no content-bearing fields exist on the wire.
        listOf("content", "question", "answer", "prompt", "note", "lessonText").forEach { field ->
            assertFalse(encoded.contains("\"$field\""), "unexpected field $field in $encoded")
        }
    }

    @Test fun defaultsAreEmptySummary() {
        val decoded = Json.decodeFromString(EducationProgressData.serializer(), "{}")
        assertEquals(0, decoded.totalSkills)
        assertEquals(emptyList(), decoded.courses)
        assertEquals(emptyList(), decoded.upcomingDeadlines)
    }
}
