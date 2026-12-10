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
import com.vayunmathur.home.network.Networking
import com.vayunmathur.home.protocol.ClusterId
import com.vayunmathur.home.protocol.HomeContract
import com.vayunmathur.home.protocol.HomeMessage
import com.vayunmathur.home.protocol.LevelCommand
import com.vayunmathur.home.protocol.OnOffCommand
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.ensureNotificationChannel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AutomationRunner"
private const val CHANNEL_ID = "home_automations"
private const val HUB_TIMEOUT_MS = 10_000L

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
    private var scope: CoroutineScope? = null
    private var jobs = mutableListOf<Job>()
    private val evaluator = AutomationEvaluator()
    private var debounceJob: Job? = null
    private var requestId = 1_000L

    /** Starts watching prefs + Wi-Fi. Gated by the caller on phone form factor. */
    fun start(scope: CoroutineScope) {
        if (this.scope != null) return
        this.scope = scope
        jobs +=
            scope.launch {
                prefs.automationsEnabled.collect { enabled ->
                    if (enabled) detector.start() else detector.stop()
                }
            }
        jobs +=
            scope.launch {
                combine(
                    detector.observation,
                    prefs.homeNetworks,
                    prefs.automationRules,
                    prefs.automationsEnabled,
                ) { observation, networks, rules, enabled ->
                    Triple(observation, networks, rules) to enabled
                }.collect { (input, enabled) ->
                    if (!enabled) return@collect
                    val (observation, networks, rules) = input
                    val now = System.currentTimeMillis()
                    evaluator.onObservation(observation, networks, rules, now)?.let { fire(it) }
                    armDebounce(rules)
                }
            }
    }

    /** Stops all watching (process teardown). */
    fun stop() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        debounceJob?.cancel()
        debounceJob = null
        detector.stop()
        scope = null
    }

    private fun armDebounce(rules: List<AutomationRule>) {
        val active = scope ?: return
        if (!evaluator.isLeavePending()) return
        if (debounceJob?.isActive == true) return
        debounceJob =
            active.launch {
                delay(AutomationEvaluator.LEAVE_DEBOUNCE_MS + 500L)
                val now = System.currentTimeMillis()
                evaluator.onDebounceElapsed(rules, now)?.let { fire(it) }
            }
    }

    private fun fire(event: AutomationTriggerEvent) {
        val active = scope ?: return
        event.rules.forEach { rule ->
            jobs +=
                active.launch {
                    val result = runRule(rule, event.atMs)
                    runCatching { prefs.recordResult(result) }
                        .onFailure { Log.status(TAG, "could not record automation result", it) }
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
            } catch (e: Exception) {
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
        val connection =
            try {
                withTimeoutOrNull(HUB_TIMEOUT_MS) {
                    networking.connect(DiscoveredHub(hub.hubId, hub.name, hub.host, hub.port))
                } ?: return false to "Hub did not answer."
            } catch (e: Exception) {
                return false to (e.message ?: "Could not connect to hub.")
            }
        try {
            connection.startReading()
            if (!connection.send(HomeMessage.Hello(HomeContract.PROTOCOL_VERSION, "Home automations"))) {
                return false to "Could not open a hub session."
            }
            val ack =
                withTimeoutOrNull(HUB_TIMEOUT_MS) {
                    connection.incoming.first { it is HomeMessage.HelloAck }
                } as? HomeMessage.HelloAck ?: return false to "Hub did not answer."
            if (ack.protocolVersion != HomeContract.PROTOCOL_VERSION) {
                return false to "Incompatible hub protocol."
            }
            val command: HomeMessage =
                if (rule.useLevel) {
                    HomeMessage.InvokeCommand(
                        requestId++,
                        nodeId,
                        rule.deviceEndpoint,
                        ClusterId.LEVEL_CONTROL,
                        LevelCommand.MOVE_TO_LEVEL,
                        mapOf(LevelCommand.ARG_LEVEL to rule.level.toString()),
                    )
                } else {
                    HomeMessage.InvokeCommand(
                        requestId++,
                        nodeId,
                        rule.deviceEndpoint,
                        ClusterId.ON_OFF,
                        if (rule.turnOn) OnOffCommand.ON else OnOffCommand.OFF,
                    )
                }
            val requestIdUsed = (command as HomeMessage.InvokeCommand).requestId
            if (!connection.send(command)) return false to "Command not sent."
            val resultMessage =
                withTimeoutOrNull(HUB_TIMEOUT_MS) {
                    connection.incoming.first {
                        it is HomeMessage.CommandResult && it.requestId == requestIdUsed
                    }
                } as? HomeMessage.CommandResult
                    ?: return false to "Hub did not confirm the command."
            return if (resultMessage.success) {
                true to "Device command confirmed by hub."
            } else {
                false to resultMessage.detail.ifBlank { "Hub refused the command." }
            }
        } finally {
            runCatching { connection.send(HomeMessage.Bye) }
            connection.close()
            networking.close()
        }
    }
}
