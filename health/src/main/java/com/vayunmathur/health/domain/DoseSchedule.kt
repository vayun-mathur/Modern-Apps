package com.vayunmathur.health.domain

import com.vayunmathur.health.data.MedicationEntry
import com.vayunmathur.health.data.RepeatUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * Works out when the next dose of a medication falls due, from the dosage
 * timing stored on the [MedicationEntry] itself.
 *
 * Reminders are just the `remindersEnabled` toggle on that record: the next
 * dose exists only while the toggle is on, the medication is still being
 * taken, and the planned end date (if any) has not passed.
 *
 * Pure: no Android, no database, no clock of its own — [nextDose] takes the moment to search from.
 * That is deliberate, because this is the part of the reminder feature most able to be quietly
 * wrong. Interval arithmetic across a month boundary, a schedule whose doses have all passed for
 * today, an end date landing mid-day, and the hour that does not exist on a spring-forward morning
 * are all handled here and all covered by tests, rather than being discovered on a device six weeks
 * later when a dose silently fails to fire.
 */
object DoseSchedule {

    /** How far ahead to look before giving up. Longer than any sane interval. */
    private const val SEARCH_DAYS = 366 * 2

    /** The date interval counting starts from: the explicit anchor, else the course start. */
    fun anchorDate(
        medication: MedicationEntry,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): LocalDate =
        medication.scheduleAnchorDate ?: medication.startedAt.toScheduleDate(java.time.ZoneId.of(timeZone.id))

    /**
     * The first dose due strictly after [from], or null if there is none.
     *
     * Strictly after, so re-arming from inside the alarm that just fired cannot pick the same
     * instant again and spin.
     */
    fun nextDose(
        medication: MedicationEntry,
        from: Instant,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Instant? {
        if (!isUsable(medication)) return null

        val startDate = from.toLocalDateTime(timeZone).date

        var date = startDate
        repeat(SEARCH_DAYS) {
            val endDate = medication.plannedEndDate
            if (endDate != null && date > endDate) return null

            firstDoseOn(medication, date, from, timeZone)?.let { return it }
            date = date.plus(1, DateTimeUnit.DAY)
        }
        return null
    }

    /** Guards that reject a medication's timing before any date arithmetic runs. */
    private fun isUsable(medication: MedicationEntry): Boolean {
        if (!medication.remindersActive) return false
        if (medication.doseTimes.filter { it in 0 until SECONDS_PER_DAY }.isEmpty()) return false
        if (medication.doseInterval < 1) return false
        if (medication.repeatUnit == RepeatUnit.Weekly && (medication.daysOfWeek and ALL_DAYS_MASK) == 0) return false
        return true
    }

    /** The first dose due on [date] strictly after [from], or null if none that day. */
    private fun firstDoseOn(
        medication: MedicationEntry,
        date: LocalDate,
        from: Instant,
        timeZone: TimeZone,
    ): Instant? {
        if (!isDoseDay(medication, date, timeZone)) return null
        val times = medication.doseTimes.filter { it in 0 until SECONDS_PER_DAY }.sorted()
        if (times.isEmpty()) return null
        for (seconds in times) {
            val candidate = LocalDateTime(date, LocalTime.fromSecondOfDay(seconds))
                .toInstant(timeZone)
            if (candidate > from) return candidate
        }
        return null
    }

    /** Whether [date] is a day this medication's timing calls for, ignoring the time of day. */
    fun isDoseDay(
        medication: MedicationEntry,
        date: LocalDate,
        timeZone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean {
        if (medication.doseInterval < 1) return false
        val anchor = anchorDate(medication, timeZone)
        if (date < anchor) return false
        medication.plannedEndDate?.let { if (date > it) return false }

        return when (medication.repeatUnit) {
            RepeatUnit.Daily -> {
                val elapsed = date.toEpochDays() - anchor.toEpochDays()
                elapsed % medication.doseInterval == 0L
            }

            RepeatUnit.Weekly -> {
                if (!medication.daysOfWeek.hasDay(date.dayOfWeek)) return false
                // Count in whole weeks from the week the anchor falls in, not from the anchor day
                // itself: "every other week on Mon and Thu" has to treat both of those as the same
                // week even though they are three days apart.
                val elapsedWeeks = weekIndex(date) - weekIndex(anchor)
                elapsedWeeks % medication.doseInterval == 0L
            }
        }
    }

    /** Whether this seven-bit mask, bit 0 = Sunday, includes [day]. Clock's bit order. */
    fun Int.hasDay(day: DayOfWeek): Boolean = (this and (1 shl day.bitIndex())) != 0

    /** Bit position for [day] in a `daysOfWeek` mask: Sunday 0, Monday 1, … Saturday 6. */
    fun DayOfWeek.bitIndex(): Int = if (this == DayOfWeek.SUNDAY) 0 else isoDayNumber

    /**
     * Which Sunday-started week [date] falls in, as a count from the epoch.
     *
     * 1970-01-01 was a Thursday, so shifting by 4 puts a Sunday at a multiple of 7 and makes
     * floor division give consecutive week numbers even for pre-1970 dates.
     */
    private fun weekIndex(date: LocalDate): Long = Math.floorDiv(date.toEpochDays() + 4, 7)

    private const val SECONDS_PER_DAY = 24 * 60 * 60
    private const val ALL_DAYS_MASK = 0x7F
}
