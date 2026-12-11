package com.vayunmathur.health.data

import androidx.room3.ColumnTypeConverter
import com.vayunmathur.library.log.Log
import java.time.Instant

/** Room type converters; never throw on out-of-range or malformed persisted values. */
class Converters {
    @ColumnTypeConverter
    fun fromTimestamp(value: Long?): Instant? = value?.let {
        runCatching { Instant.ofEpochMilli(it) }
            .onFailure { err -> Log.error(TAG, "Invalid persisted timestamp", err) }
            .getOrNull()
    }

    @ColumnTypeConverter
    fun dateToTimestamp(date: Instant?): Long? = date?.toEpochMilli()

    @ColumnTypeConverter
    fun toTS(date: kotlin.time.Instant): Long = date.toEpochMilliseconds()

    @ColumnTypeConverter
    fun fromTS(timestamp: Long): kotlin.time.Instant =
        runCatching { kotlin.time.Instant.fromEpochMilliseconds(timestamp) }
            .onFailure { err -> Log.error(TAG, "Invalid persisted kotlin timestamp", err) }
            .getOrElse { kotlin.time.Instant.fromEpochMilliseconds(0L) }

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
        runCatching { kotlinx.datetime.LocalDate.fromEpochDays(days) }
            .onFailure { err -> Log.error(TAG, "Invalid persisted epoch days", err) }
            .getOrElse { EPOCH_DATE }

    @ColumnTypeConverter
    fun fromLocalDateNullable(date: kotlinx.datetime.LocalDate?): Long? = date?.toEpochDays()

    @ColumnTypeConverter
    fun toLocalDateNullable(days: Long?): kotlinx.datetime.LocalDate? =
        days?.let {
            runCatching { kotlinx.datetime.LocalDate.fromEpochDays(it) }
                .onFailure { err -> Log.error(TAG, "Invalid persisted nullable epoch days", err) }
                .getOrNull()
        }

    private companion object {
        const val TAG = "HealthConverters"
        val EPOCH_DATE = kotlinx.datetime.LocalDate(1970, 1, 1)
    }
}
