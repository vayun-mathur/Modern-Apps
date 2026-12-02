package com.vayunmathur.health.data

import androidx.room3.ColumnTypeConverter
import java.time.Instant

/** Type representing converters. */
class Converters {
    @ColumnTypeConverter
    fun fromTimestamp(value: Long?): Instant? = value?.let { Instant.ofEpochMilli(it) }

    @ColumnTypeConverter
    fun dateToTimestamp(date: Instant?): Long? = date?.toEpochMilli()

    @ColumnTypeConverter
    fun toTS(date: kotlin.time.Instant): Long = date.toEpochMilliseconds()

    @ColumnTypeConverter
    fun fromTS(timestamp: Long): kotlin.time.Instant = kotlin.time.Instant.fromEpochMilliseconds(timestamp)

    /** Dose times, stored as comma-separated seconds-since-midnight. */
    @ColumnTypeConverter
    fun fromIntList(value: List<Int>): String = value.joinToString(",")

    @ColumnTypeConverter
    fun toIntList(value: String): List<Int> =
        if (value.isBlank()) emptyList() else value.split(",").mapNotNull { it.trim().toIntOrNull() }

    @ColumnTypeConverter
    fun fromLocalDate(date: kotlinx.datetime.LocalDate): Long = date.toEpochDays()

    @ColumnTypeConverter
    fun toLocalDate(days: Long): kotlinx.datetime.LocalDate =
        kotlinx.datetime.LocalDate.fromEpochDays(days)

    @ColumnTypeConverter
    fun fromLocalDateNullable(date: kotlinx.datetime.LocalDate?): Long? = date?.toEpochDays()

    @ColumnTypeConverter
    fun toLocalDateNullable(days: Long?): kotlinx.datetime.LocalDate? =
        days?.let { kotlinx.datetime.LocalDate.fromEpochDays(it) }
}
