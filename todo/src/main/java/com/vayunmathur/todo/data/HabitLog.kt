package com.vayunmathur.todo.data

import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One completion of a recurring task, recorded on the local calendar day it happened.
 *
 * Local-only: habit history is never added to relay envelopes or sync snapshots, so it
 * does not leave the device that recorded it. The unique index on ([todoSyncId],
 * [localDate]) makes logging the same task twice on one day a no-op — completing,
 * un-completing and re-completing on the same day still records a single day.
 */
@Entity(indices = [Index(value = ["todoSyncId", "localDate"], unique = true), Index("todoSyncId")])
data class HabitLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** [Todo.syncId] of the recurring task that was completed. */
    val todoSyncId: String,
    /** Local calendar day of the completion, ISO-8601 (`yyyy-MM-dd`). */
    val localDate: String,
    /** Epoch ms the completion happened. */
    val completedAt: Long,
)
