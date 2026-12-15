package com.vayunmathur.openassistant.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.DetailLazyColumn
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.openassistant.R
import com.vayunmathur.openassistant.domain.EnrollmentModelData
import com.vayunmathur.openassistant.service.WakeWordController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * Voice enrollment UI for the wake word, opened from Settings' Enroll
 * action while the detector reports NEEDS_ENROLLMENT.
 *
 * Enrollment is deliberately literal: the user says the keyphrase
 * [EnrollmentModelData.SAMPLE_COUNT] times, each take is recorded as
 * 16 kHz mono PCM, and the takes are stored as the keyphrase sound
 * model through [WakeWordController.enrollKeyphrase]. Nothing is
 * enrolled until every take exists, and a failure (no microphone
 * permission, no bound voice-interaction service, or the platform
 * refusing the model store) is shown as-is rather than faked.
 */
class KeyphraseEnrollmentActivity : MaActivity() {
    @Composable
    override fun Content() {
        EnrollmentScreen(hint = WakeWordController.KEYPHRASE, onDone = { finish() })
    }

    /** Shared constants for KeyphraseEnrollmentActivity. */
    companion object {
        private const val TAG = "OA EnrollUi"
    }
}

@Composable
private fun EnrollmentScreen(
    hint: String,
    onDone: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val samples = remember { mutableStateListOf<ByteArray>() }
    var recording by remember { mutableStateOf(false) }
    var enrolling by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Boolean?>(null) }
    var micDenied by remember { mutableStateOf(false) }

    fun recordNext() {
        recording = true
        scope.launch {
            val pcm =
                runCatching { recordSample() }
                    .onFailure { Log.error("OA EnrollUi", "sample recording failed", it) }
                    .getOrNull()
            recording = false
            if (pcm != null) {
                samples.add(pcm)
                if (samples.size >= EnrollmentModelData.SAMPLE_COUNT) {
                    enrolling = true
                    WakeWordController.enrollKeyphrase(samples.toList()) { ok ->
                        enrolling = false
                        result = ok
                    }
                }
            }
        }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            micDenied = !granted
            if (granted) recordNext()
        }

    DetailLazyColumn(
        title = stringResource(R.string.enrollment_title),
        onNavigateBack = onDone,
    ) {
        item {
            Text(
                text = stringResource(R.string.enrollment_instructions, hint),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
        item {
            Text(
                text =
                    when {
                        result == true -> stringResource(R.string.enrollment_done)
                        result == false -> stringResource(R.string.enrollment_failed)
                        micDenied -> stringResource(R.string.enrollment_mic_denied)
                        enrolling -> stringResource(R.string.enrollment_storing)
                        recording -> stringResource(R.string.enrollment_listening)
                        else ->
                            stringResource(
                                R.string.enrollment_progress,
                                samples.size + 1,
                                EnrollmentModelData.SAMPLE_COUNT,
                            )
                    },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
        item {
            Button(
                onClick = {
                    if (result != null) {
                        onDone()
                    } else if (ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO,
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        recordNext()
                    } else {
                        permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                },
                enabled = !recording && !enrolling,
            ) {
                Text(
                    stringResource(
                        if (result != null) {
                            R.string.enrollment_finish
                        } else {
                            R.string.enrollment_record
                        },
                    ),
                )
            }
        }
    }
}

/** Records one spoken take: ~2.5 s of 16 kHz mono PCM16 from the mic. */
private suspend fun recordSample(): ByteArray =
    withContext(Dispatchers.IO) {
        val sampleRate = 16000
        val minBuffer =
            AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
        check(minBuffer > 0) { "unsupported AudioRecord configuration" }
        val record =
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer,
            )
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord failed to initialize" }
            record.startRecording()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(minBuffer)
            val targetBytes = sampleRate * 2 * 5 / 2 // 2.5 s of PCM16
            while (out.size() < targetBytes) {
                val read = record.read(buffer, 0, minOf(buffer.size, targetBytes - out.size()))
                if (read > 0) {
                    out.write(buffer, 0, read)
                } else if (read < 0) {
                    break
                }
            }
            out.toByteArray()
        } finally {
            runCatching { record.stop() }
            record.release()
        }
    }
