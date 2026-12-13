package com.vayunmathur.communicate.data

import android.Manifest
import android.app.Application
import android.app.role.RoleManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.communicate.notifications.ConversationSpace
import com.vayunmathur.communicate.notifications.ConversationTarget
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Startup and inbox state holder for `:communicate`.
 *
 * Preloads local lines (`sim`, `wa`, `signal`, `rcs`) plus disk-cached Google
 * Voice threads off the main thread so `Route.Loading` resolves immediately
 * into populated `Route.Messages` without waiting on any live Google Voice HTTP
 * request or Direct Share target publishing. Live Google Voice threads refresh
 * in the background and merge into [threads] as soon as they arrive. When the
 * default-SMS role or `READ_SMS` permission is not yet held, [hasLoaded]
 * completes immediately so [com.vayunmathur.communicate.ui.MessagesScreen] can
 * render the role/permission gate without stalling.
 */
class CommunicateViewModel internal constructor(
    application: Application,
    private val canLoad: (Context) -> Boolean,
    private val loadLocalAndCached: suspend (Context) -> List<SmsThread>,
    private val loadLiveGoogleVoice: suspend (Context) -> List<SmsThread>?,
    private val loadMergedLive: suspend (Context) -> List<SmsThread>,
    private val publishShareTargets: (Context, List<SmsThread>) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : AndroidViewModel(application) {
    constructor(application: Application) : this(
        application = application,
        canLoad = ::canLoadSmsThreads,
        loadLocalAndCached = { CommunicateRepository.loadSmsThreadsLocalAndCached(it) },
        loadLiveGoogleVoice = { CommunicateRepository.fetchLiveGoogleVoiceThreads(it) },
        loadMergedLive = { CommunicateRepository.loadSmsThreadsMerged(it) },
        publishShareTargets = ::publishConversationShareTargets,
    )

    private val appContext = application.applicationContext

    private val _threads = MutableStateFlow<List<SmsThread>?>(null)

    /** Latest loaded conversation threads, or null before the first permitted load finishes. */
    val threads: StateFlow<List<SmsThread>?> = _threads.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once initial thread loading (or gate detection) has completed — even when empty. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private var gvRefreshJob: Job? = null
    private var shareTargetsJob: Job? = null

    init {
        viewModelScope.launch {
            var shouldRefreshGv = false
            try {
                if (canLoad(appContext)) {
                    val rows = withContext(ioDispatcher) { loadLocalAndCached(appContext) }
                    _threads.value = rows
                    _hasLoaded.value = true
                    launchShareTargetsUpdate(rows)
                    shouldRefreshGv = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.error("CommunicateViewModel", "Initial thread preload failed", error)
                if (_threads.value == null) _threads.value = emptyList()
            } finally {
                _hasLoaded.value = true
            }
            if (shouldRefreshGv) {
                launchBackgroundGoogleVoiceRefresh()
            }
        }
    }

    /**
     * Reloads merged conversation threads across all active lines and refreshes
     * Direct Share targets asynchronously.
     */
    suspend fun refreshThreads(): List<SmsThread> {
        gvRefreshJob?.cancel()
        val rows = withContext(ioDispatcher) { loadMergedLive(appContext) }
        _threads.value = rows
        _hasLoaded.value = true
        launchShareTargetsUpdate(rows)
        return rows
    }

    private fun launchBackgroundGoogleVoiceRefresh() {
        gvRefreshJob?.cancel()
        gvRefreshJob =
            viewModelScope.launch {
                try {
                    val liveGv = withContext(ioDispatcher) { loadLiveGoogleVoice(appContext) } ?: return@launch
                    var merged: List<SmsThread>? = null
                    var changed = false
                    _threads.update { current ->
                        val base = current ?: return@update current
                        val updated = mergeGoogleVoiceThreads(base, liveGv)
                        if (updated != base) {
                            merged = updated
                            changed = true
                            updated
                        } else {
                            base
                        }
                    }
                    if (changed) {
                        merged?.let { launchShareTargetsUpdate(it) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    Log.status("CommunicateViewModel", "Background Google Voice refresh failed", error)
                }
            }
    }

    private fun launchShareTargetsUpdate(rows: List<SmsThread>) {
        shareTargetsJob?.cancel()
        shareTargetsJob =
            viewModelScope.launch(ioDispatcher) {
                try {
                    publishShareTargets(appContext, rows)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    Log.status("CommunicateViewModel", "Direct Share target publish failed", error)
                }
            }
    }
}

/** Replaces all Google Voice rows in [current] with [liveGoogleVoice], sorted newest first. */
internal fun mergeGoogleVoiceThreads(
    current: List<SmsThread>,
    liveGoogleVoice: List<SmsThread>,
): List<SmsThread> =
    (current.filter { it.line != CommunicateLine.GoogleVoice } + liveGoogleVoice)
        .sortedByDescending { it.timestampMillis }

private fun canLoadSmsThreads(context: Context): Boolean {
    val roleHeld =
        runCatching {
            context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_SMS) == true
        }.getOrDefault(false)
    val hasSmsPermission =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
    return roleHeld && hasSmsPermission
}

internal fun publishConversationShareTargets(
    context: Context,
    rows: List<SmsThread>,
) {
    ConversationSpace.publishShareTargets(
        context,
        rows.map { thread ->
            ConversationTarget(
                line = thread.line,
                address = thread.address,
                remoteId = thread.remoteId,
                threadId = thread.threadId,
                isGroup = thread.isGroup,
                title = if (thread.isGroup) thread.groupTitle ?: thread.displayName else null,
                personName = thread.displayName ?: thread.groupTitle ?: thread.address,
                subscriptionId = thread.subscriptionId,
            )
        },
    )
}
