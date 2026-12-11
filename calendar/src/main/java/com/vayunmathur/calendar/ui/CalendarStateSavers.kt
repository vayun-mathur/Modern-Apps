package com.vayunmathur.calendar.ui

import androidx.compose.runtime.saveable.Saver
import com.vayunmathur.calendar.domain.RRule
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.json.Json

internal val LocalDateSaver: Saver<LocalDate, Long> =
    Saver(
        save = { it.toEpochDays() },
        restore = { LocalDate.fromEpochDays(it) },
    )

internal val LocalTimeSaver: Saver<LocalTime, Int> =
    Saver(
        save = { it.toSecondOfDay() },
        restore = { LocalTime.fromSecondOfDay(it) },
    )

internal val LocalDateListSaver: Saver<List<LocalDate>, ArrayList<Long>> =
    Saver(
        save = { ArrayList(it.map(LocalDate::toEpochDays)) },
        restore = { list -> list.map(LocalDate::fromEpochDays) },
    )

internal val DayOfWeekListSaver: Saver<List<DayOfWeek>, ArrayList<Int>> =
    Saver(
        save = { ArrayList(it.map { d -> d.isoDayNumber }) },
        restore = { list -> list.mapNotNull { num -> DayOfWeek.entries.find { it.isoDayNumber == num } } },
    )

internal val IntListSaver: Saver<List<Int>, ArrayList<Int>> =
    Saver(
        save = { ArrayList(it) },
        restore = { it.toList() },
    )

internal val IntSetSaver: Saver<Set<Int>, ArrayList<Int>> =
    Saver(
        save = { ArrayList(it) },
        restore = { it.toSet() },
    )

internal val NullableRRuleSaver: Saver<RRule?, String> =
    Saver(
        save = { rule -> rule?.let { Json.encodeToString(it) }.orEmpty() },
        restore = { raw -> if (raw.isEmpty()) null else runCatching { Json.decodeFromString<RRule>(raw) }.getOrNull() },
    )

internal val EndConditionSaver: Saver<RRule.EndCondition, String> =
    Saver(
        save = { Json.encodeToString(it) },
        restore = { raw ->
            runCatching { Json.decodeFromString<RRule.EndCondition>(raw) }
                .getOrDefault(RRule.EndCondition.Never)
        },
    )
