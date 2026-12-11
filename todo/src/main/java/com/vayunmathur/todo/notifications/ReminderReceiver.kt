package com.vayunmathur.todo.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vayunmathur.library.log.Log
import com.vayunmathur.todo.data.TodoRepository
import com.vayunmathur.todo.data.TodoSettings
import com.vayunmathur.todo.data.getListBySyncId
import com.vayunmathur.todo.data.getLists
import com.vayunmathur.todo.domain.TodoQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone

/** Fires a task's reminder, or the daily digest. */
class ReminderReceiver : BroadcastReceiver() {
    // Broad catch: alarm delivery failures must log without aborting pending.finish().
    @Suppress("TooGenericExceptionCaught")
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val repo = TodoRepository.get(app)
        val pending = goAsync()
        repo.appScope.launch {
            try {
                when (intent.action) {
                    ReminderScheduler.ACTION_REMINDER -> remind(
                        app,
                        repo,
                        intent.getStringExtra(ReminderScheduler.EXTRA_SYNC_ID),
                        intent.getLongExtra(ReminderScheduler.EXTRA_FIRE_AT, 0L),
                    )
                    DigestScheduler.ACTION_DIGEST -> digest(app, repo)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.error(TAG, "reminder broadcast handling failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun remind(context: Context, repo: TodoRepository, syncId: String?, scheduledAt: Long) {
        val todo = syncId?.let { repo.getBySyncId(it) } ?: return
        val at = todo.reminderAt ?: return
        // A reminder that moved later since this alarm was set is re-armed by reconcile.
        val now = System.currentTimeMillis()
        if (todo.done || todo.deleted || at > now + EARLY_SLACK_MS) return
        val channelName = todo.listSyncId?.let { repo.getListBySyncId(it)?.name }
            ?: context.getString(com.vayunmathur.todo.R.string.view_inbox)
        ReminderNotifications.postReminder(context, todo, channelName)
        // Nothing in the data changed, so arm only this repeating task's next occurrence
        // without cancelling co-scheduled alarms for other tasks at the same instant.
        if (todo.recurrence != null) {
            ReminderScheduler.rearmOne(context, todo, maxOf(now, at, scheduledAt) + 1)
        }
    }

    private suspend fun digest(context: Context, repo: TodoRepository) {
        val settings = TodoSettings(context)
        if (!settings.digestEnabledNow()) return
        val now = System.currentTimeMillis()
        val zone = TimeZone.currentSystemDefault()
        val counts = TodoQuery.digestCounts(repo.getAll(), repo.getLists(), now, zone)
        if (counts.today + counts.overdue > 0) {
            ReminderNotifications.postDigest(context, counts.today, counts.overdue)
        }
        // Advance past EARLY_SLACK_MS so an alarm delivered slightly early does not
        // re-arm for the same day seconds later.
        DigestScheduler.schedule(
            context,
            settings.digestEnabledNow(),
            settings.digestMinutesNow(),
            now + EARLY_SLACK_MS,
        )
    }

    private companion object {
        const val TAG = "ReminderReceiver"
        const val EARLY_SLACK_MS = 60_000L
    }
}
