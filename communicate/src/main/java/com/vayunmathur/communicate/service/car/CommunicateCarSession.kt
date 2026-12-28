package com.vayunmathur.communicate.service.car

import android.content.Intent
import android.speech.tts.TextToSpeech
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.vayunmathur.communicate.data.CommunicateCallLogEntry
import com.vayunmathur.communicate.data.CommunicateLine
import com.vayunmathur.communicate.data.CommunicateRepository
import com.vayunmathur.communicate.data.LineChoice
import com.vayunmathur.communicate.data.SmsThread
import com.vayunmathur.communicate.data.googlevoice.GoogleVoiceParser
import com.vayunmathur.communicate.data.loadCallLogsMerged
import com.vayunmathur.communicate.data.loadSmsThreadsMerged
import com.vayunmathur.communicate.data.markRcsRead
import com.vayunmathur.communicate.data.markSignalRead
import com.vayunmathur.communicate.data.markSimThreadRead
import com.vayunmathur.communicate.data.markWhatsAppRead
import com.vayunmathur.communicate.data.placeCallForLine
import com.vayunmathur.communicate.data.sendMessage
import com.vayunmathur.communicate.data.updateGoogleVoiceThread
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * The Car App Library [Session] for messaging + calls.
 *
 * Loads merged threads and call logs off the main thread, routes replies,
 * mark-as-read, and calls through [CommunicateRepository], and owns a
 * lifecycle-bound [TextToSpeech] engine for driving-safe Read Aloud.
 */
class CommunicateCarSession : Session() {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val repository = CommunicateRepository

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingUtterance: String? = null

    init {
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onDestroy(owner: LifecycleOwner) {
                    runCatching {
                        tts?.stop()
                        tts?.shutdown()
                    }
                    tts = null
                    ttsReady = false
                    pendingUtterance = null
                    scope.cancel()
                }
            },
        )
    }

    override fun onCreateScreen(intent: Intent): Screen = CommunicateCarThreadListScreen(carContext, this)

    /** Thread → reply choice, mirroring the phone conversation screen. */
    fun lineChoiceFor(thread: SmsThread): LineChoice =
        when (thread.line) {
            CommunicateLine.GoogleVoice -> LineChoice.GoogleVoice
            CommunicateLine.WhatsApp -> LineChoice.WhatsApp
            CommunicateLine.Signal -> LineChoice.Signal
            CommunicateLine.Rcs -> LineChoice.Rcs
            CommunicateLine.Sim ->
                LineChoice.Sim(
                    thread.subscriptionId ?: -1,
                    thread.displayName ?: thread.address,
                )
        }

    /** GoogleVoice threads are read-only in the car until the token follow-up. */
    fun canReply(thread: SmsThread): Boolean = thread.line != CommunicateLine.GoogleVoice

    fun refreshThreads(onDone: (List<SmsThread>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val threads =
                runCatching {
                    repository.loadSmsThreadsMerged(carContext)
                }.getOrDefault(emptyList())
            scope.launch(Dispatchers.Main) { onDone(threads) }
        }
    }

    fun refreshCalls(onDone: (List<CommunicateCallLogEntry>) -> Unit) {
        scope.launch(Dispatchers.IO) {
            val calls =
                runCatching {
                    repository.loadCallLogsMerged(carContext)
                }.getOrDefault(emptyList())
            scope.launch(Dispatchers.Main) { onDone(calls) }
        }
    }

    /** Places a voice call on [line] off the main thread. */
    fun placeCall(
        number: String,
        line: CommunicateLine = CommunicateLine.Sim,
    ) {
        if (number.isBlank()) return
        scope.launch(Dispatchers.IO) {
            runCatching { repository.placeCallForLine(carContext, line, number, number, video = false) }
        }
    }

    /** Sends a quick or voice reply on [thread] off the main thread. */
    fun sendReply(
        thread: SmsThread,
        replyText: String,
        onDone: (Boolean) -> Unit = {},
    ) {
        val text = replyText.trim()
        if (!canReply(thread) || text.isBlank()) {
            onDone(false)
            return
        }
        scope.launch(Dispatchers.IO) {
            val ok =
                runCatching {
                    repository.sendMessage(
                        carContext,
                        lineChoiceFor(thread),
                        thread.address,
                        text,
                        threadRemoteId = thread.remoteId,
                        participants = thread.participants,
                    )
                }.getOrDefault(false)
            scope.launch(Dispatchers.Main) { onDone(ok) }
        }
    }

    /** Marks [thread] as read across SIM, Google Voice, WhatsApp, Signal, and RCS. */
    fun markThreadRead(
        thread: SmsThread,
        onDone: () -> Unit = {},
    ) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                when (thread.line) {
                    CommunicateLine.Sim -> repository.markSimThreadRead(carContext, thread.threadId)
                    CommunicateLine.GoogleVoice ->
                        thread.remoteId?.let { id ->
                            repository.updateGoogleVoiceThread(
                                carContext,
                                id,
                                GoogleVoiceParser.ThreadAction.MarkRead,
                            )
                        }
                    CommunicateLine.WhatsApp ->
                        repository.markWhatsAppRead(
                            carContext,
                            thread.remoteId,
                            thread.address,
                            null,
                        )
                    CommunicateLine.Signal ->
                        repository.markSignalRead(
                            carContext,
                            thread.remoteId,
                            thread.address,
                            null,
                        )
                    CommunicateLine.Rcs ->
                        repository.markRcsRead(
                            carContext,
                            thread.remoteId,
                            thread.address,
                        )
                }
            }.onFailure { error ->
                Log.status(TAG, "Mark as read failed for ${thread.line}", error)
            }
            scope.launch(Dispatchers.Main) { onDone() }
        }
    }

    /** Reads [text] aloud over Android TTS so drivers can listen hands-free. */
    fun speakAloud(text: String) {
        val utterance = text.trim()
        if (utterance.isEmpty()) return
        val existing = tts
        if (existing != null && ttsReady) {
            runCatching { existing.speak(utterance, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID) }
            return
        }
        pendingUtterance = utterance
        if (existing == null) {
            runCatching {
                tts =
                    TextToSpeech(carContext) { status ->
                        if (status == TextToSpeech.SUCCESS) {
                            ttsReady = true
                            tts?.language = Locale.getDefault()
                            val queued = pendingUtterance
                            pendingUtterance = null
                            if (!queued.isNullOrBlank()) {
                                runCatching { tts?.speak(queued, TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID) }
                            }
                        }
                    }
            }.onFailure { error ->
                Log.status(TAG, "TextToSpeech init failed", error)
            }
        }
    }

    private companion object {
        const val TAG = "CommunicateCarSession"
        const val UTTERANCE_ID = "communicate-car-read-aloud"
    }
}
