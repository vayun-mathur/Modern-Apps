package com.vayunmathur.recorder.data

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import com.vayunmathur.library.util.DatabaseItem
import kotlinx.serialization.Serializable

/**
 * One saved voice recording: Room row plus the `.m4a` file named by
 * [fileName] under the app-private `recordings/` directory.
 */
@Serializable
@Entity
data class Recording(
    @PrimaryKey(autoGenerate = true) override val id: Long = 0,
    val title: String,
    /** Epoch millis when recording stopped and the row was saved. */
    val createdAt: Long,
    val durationMs: Long,
    val fileName: String,
    val sizeBytes: Long,
    /**
     * On-device transcript of the audio (empty until transcribed).
     * Recorder-private: never shared, exported, or sent to another app.
     */
    val transcript: String = "",
) : DatabaseItem
