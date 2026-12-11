package com.vayunmathur.home.platform

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.vayunmathur.home.MainActivity
import com.vayunmathur.home.R
import com.vayunmathur.home.data.HomePrefs
import com.vayunmathur.home.domain.AutomationActionKind
import com.vayunmathur.home.domain.AutomationEvaluator
import com.vayunmathur.home.domain.AutomationRule
import com.vayunmathur.home.domain.AutomationRunResult
import com.vayunmathur.home.domain.AutomationTriggerEvent
import com.vayunmathur.home.intents.TodoTaskClient
import com.vayunmathur.home.network.DiscoveredHub
import com.vayunmathur.home.network.HubConnection
import com.vayunmathur.home.network.Networking
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffCommand
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.ensureNotificationChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "AutomationRunner"
private const val CHANNEL_ID = "home_automations"
private const val HUB_TIMEOUT_MS = 10_000L
private const val DEBOUNCE_GRACE_MS = 500L
private const val INITIAL_REQUEST_ID = 1_000L

/**
 * Executes automation rules when the pure [AutomationEvaluator] decides the
 * phone arrived home or left home.
 *
 * Actions only ever report what really happened: a Matter command with no
 * live hub session connects to the remembered hub and waits for its
 * CommandResult (no hub, or no answer, is recorded as a failure, never a
 * success), a Todo action reports failure when Todo is absent, and a
 * notification reports failure when notifications are not granted.
 */
class AutomationRunner(
    private val appContext: Context,
    private val prefs: HomePrefs,
    private val detector: WifiHomeDetector,
) {
    private val evaluatorLock = Any()
    private val evaluator = AutomationEvaluator()
    private val nextRequestId = AtomicLong(INITIAL_REQUEST_ID)

    @Volatile private var latestRules: List<AutomationRule> = emptyList()
    private var runnerScope: CoroutineScope? = null
    private var debounceJob: Job? = null

    /** Starts watching prefs + Wi-Fi. Gated by the caller on phone form factor. */
    fun start(scope: CoroutineScope) {
        if (runnerScope != null) return
        val childScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        runnerScope = childScope
        childScope.launch {
            prefs.automationsEnabled.collect { enabled ->
                if (enabled) detector.start() else detector.stop()
            }
        }
        childScope.launch {
            combine(
                detector.observation,
                prefs.homeNetworks,
                prefs.automationRules,
                prefs.automationsEnabled,
            ) { observation, networks, rules, enabled ->
                Triple(observation, networks, rules) to enabled
            }.collect { (input, enabled) ->
                if (!enabled) {
                    cancelDebounce()
                    return@collect
                }
                val (observation, networks, rules) = input
                latestRules = rules
                val now = System.currentTimeMillis()
                val (event, leavePending) =
                    synchronized(evaluatorLock) {
                        evaluator.onObservation(observation, networks, rules, now) to evaluator.isLeavePending()
                    }
                event?.let { fire(it) }
                if (leavePending) armDebounce() else cancelDebounce()
            }
        }
    }

    /** Stops all watching (process teardown). */
    fun stop() {
        cancelDebounce()
        runnerScope?.cancel()
        runnerScope = null
        detector.stop()
    }

    private fun armDebounce() {
        val active = runnerScope ?: return
        if (debounceJob?.isActive == true) return
        debounceJob =
            active.launch {
                delay(AutomationEvaluator.LEAVE_DEBOUNCE_MS + DEBOUNCE_GRACE_MS)
                val now = System.currentTimeMillis()
                val event = synchronized(evaluatorLock) { evaluator.onDebounceElapsed(latestRules, now) }
                event?.let { fire(it) }
            }
    }

    private fun cancelDebounce() {
        debounceJob?.cancel()
        debounceJob = null
    }

    private fun fire(event: AutomationTriggerEvent) {
        val active = runnerScope ?: return
        event.rules.forEach { rule ->
            active.launch {
                val result = runRule(rule, event.atMs)
                try {
                    prefs.recordResult(result)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    Log.status(TAG, "could not record automation result", e)
                }
            }
        }
    }

    private suspend fun runRule(
        rule: AutomationRule,
        firedAtMs: Long,
    ): AutomationRunResult {
        val outcome =
            try {
                when (rule.actionKind) {
                    AutomationActionKind.NOTIFICATION -> runNotification(rule)
                    AutomationActionKind.TODO_TASK -> runTodo(rule)
                    AutomationActionKind.MATTER_DEVICE -> runMatter(rule)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.status(TAG, "automation action I/O failure", e)
                false to (e.message ?: "Action failed.")
            } catch (e: SecurityException) {
                Log.status(TAG, "automation action permission refused", e)
                false to (e.message ?: "Permission required.")
            } catch (e: IllegalStateException) {
                Log.status(TAG, "automation action failed", e)
                false to (e.message ?: "Action failed.")
            }
        return AutomationRunResult(rule.id, firedAtMs, outcome.first, outcome.second)
    }

    private fun runNotification(rule: AutomationRule): Pair<Boolean, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, "android.permission.POST_NOTIFICATIONS") !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false to "Notifications not granted."
        }
        appContext.ensureNotificationChannel(
            CHANNEL_ID,
            appContext.getString(R.string.auto_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        val intent =
            PendingIntent.getActivity(
                appContext,
                rule.id.hashCode(),
                Intent(appContext, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val text = rule.text.ifBlank { rule.name }
        val notification =
            android.app.Notification
                .Builder(appContext, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_home_hub)
                .setContentTitle(rule.name)
                .setContentText(text)
                .setContentIntent(intent)
                .setAutoCancel(true)
                .build()
        val manager =
            appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return false to "No notification service."
        manager.notify(rule.id.hashCode(), notification)
        return true to "Notification posted."
    }

    private suspend fun runTodo(rule: AutomationRule): Pair<Boolean, String> {
        if (!TodoTaskClient.isInstalled(appContext)) return false to "Todo app not installed."
        val title = rule.text.ifBlank { rule.name }
        val created = TodoTaskClient.createTask(appContext, title)
        return if (created != null) true to "Task created." else false to "Todo did not confirm the task."
    }

    private suspend fun runMatter(rule: AutomationRule): Pair<Boolean, String> {
        val hub = prefs.lastHub.first() ?: return false to "No hub connected yet."
        val nodeId = rule.deviceNodeId ?: return false to "No device chosen."
        val networking = Networking(appContext)
        return try {
            val connection =
                withTimeoutOrNull(HUB_TIMEOUT_MS) {
                    networking.connect(DiscoveredHub(hub.hubId, hub.name, hub.host, hub.port))
                }
            if (connection == null) {
                false to "Hub did not answer."
            } else {
                try {
                    runMatterOnConnection(connection, rule, nodeId)
                } finally {
                    if (!connection.isClosed) {
                        runCatching { connection.send(HomeMessage.Bye) }
                    }
                    connection.close()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.status(TAG, "could not connect to remembered hub for automation", e)
            false to (e.message ?: "Could not connect to hub.")
        } catch (e: SecurityException) {
            Log.status(TAG, "local network access refused for automation", e)
            false to "Local network access is off."
        } finally {
            networking.close()
        }
    }

    private suspend fun runMatterOnConnection(
        connection: HubConnection,
        rule: AutomationRule,
        nodeId: Long,
    ): Pair<Boolean, String> {
        connection.startReading()
        val handshakeError = performHandshake(connection)
        if (handshakeError != null) return false to handshakeError
        val command = buildMatterCommand(rule, nodeId)
        if (!connection.send(command)) return false to "Command not sent."
        val resultMessage =
            withTimeoutOrNull(HUB_TIMEOUT_MS) {
                connection.incoming.first {
                    it is HomeMessage.CommandResult && it.requestId == command.requestId
                }
            } as? HomeMessage.CommandResult
                ?: return false to "Hub did not confirm the command."
        return if (resultMessage.success) {
            true to "Device command confirmed by hub."
        } else {
            false to resultMessage.detail.ifBlank { "Hub refused the command." }
        }
    }

    private suspend fun performHandshake(connection: HubConnection): String? {
        if (!connection.send(HomeMessage.Hello(HomeContract.PROTOCOL_VERSION, "Home automations"))) {
            return "Could not open a hub session."
        }
        val ack =
            withTimeoutOrNull(HUB_TIMEOUT_MS) {
                connection.incoming.first { it is HomeMessage.HelloAck }
            } as? HomeMessage.HelloAck ?: return "Hub did not answer."
        return if (ack.protocolVersion == HomeContract.PROTOCOL_VERSION) null else "Incompatible hub protocol."
    }

    private fun buildMatterCommand(
        rule: AutomationRule,
        nodeId: Long,
    ): HomeMessage.InvokeCommand {
        val reqId = nextRequestId.getAndIncrement()
        return if (rule.useLevel) {
            HomeMessage.InvokeCommand(
                reqId,
                nodeId,
                rule.deviceEndpoint,
                ClusterId.LEVEL_CONTROL,
                LevelCommand.MOVE_TO_LEVEL,
                mapOf(LevelCommand.ARG_LEVEL to rule.level.toString()),
            )
        } else {
            HomeMessage.InvokeCommand(
                reqId,
                nodeId,
                rule.deviceEndpoint,
                ClusterId.ON_OFF,
                if (rule.turnOn) OnOffCommand.ON else OnOffCommand.OFF,
            )
        }
    }
}
