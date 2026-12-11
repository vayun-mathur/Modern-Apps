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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Startup and inbox state holder for `:communicate`.
 *
 * Preloads merged conversation threads off the main thread so `Route.Loading`
 * resolves straight into populated `Route.Messages` without flashing an empty
 * inbox. When the default-SMS role or `READ_SMS` permission is not yet held,
 * [hasLoaded] completes immediately so [com.vayunmathur.communicate.ui.MessagesScreen]
 * can render the role/permission gate without stalling.
 */
class CommunicateViewModel(application: Application) : AndroidViewModel(application) {
    private val appContext = application.applicationContext

    private val _threads = MutableStateFlow<List<SmsThread>?>(null)

    /** Latest loaded conversation threads, or null before the first permitted load finishes. */
    val threads: StateFlow<List<SmsThread>?> = _threads.asStateFlow()

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once initial thread loading (or gate detection) has completed — even when empty. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    init {
        viewModelScope.launch {
            try {
                if (canLoadSmsThreads(appContext)) {
                    refreshThreads()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Log.error("CommunicateViewModel", "Initial thread preload failed", error)
                if (_threads.value == null) _threads.value = emptyList()
            } finally {
                _hasLoaded.value = true
            }
        }
    }

    /** Reloads merged conversation threads across all active lines and refreshes Direct Share targets. */
    suspend fun refreshThreads(): List<SmsThread> {
        val rows =
            withContext(Dispatchers.IO) {
                val loaded = CommunicateRepository.loadSmsThreadsMerged(appContext)
                publishConversationShareTargets(appContext, loaded)
                loaded
            }
        _threads.value = rows
        _hasLoaded.value = true
        return rows
    }
}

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
