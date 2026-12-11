package com.vayunmathur.screentime.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.widgets.MaWidget
import com.vayunmathur.library.widgets.MaWidgetReceiver
import com.vayunmathur.screentime.MainActivity
import com.vayunmathur.screentime.R
import com.vayunmathur.screentime.platform.AppTimers
import com.vayunmathur.screentime.platform.UsageAccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private const val TAG = "ScreenTimeWidget"

internal val TotalMinutesKey = longPreferencesKey("screentime_total_minutes")
internal val TopLabelKey = stringPreferencesKey("screentime_top_label")
internal val TopMinutesKey = longPreferencesKey("screentime_top_minutes")

/**
 * Today's screen time at a glance.
 *
 * Shows the day's total plus the top app, refreshed whenever the coordinator reconciles
 * (timer spent, window boundary) and on the standard widget update path. Tapping opens the
 * dashboard. State is written by the app process into Glance preferences; the widget itself
 * never queries UsageStats (no cross-process permission story to maintain).
 */
class ScreenTimeGlanceWidget : MaWidget<Unit>() {
    override suspend fun loadData(
        context: Context,
        id: GlanceId,
    ): Unit = Unit

    override fun previewData(context: Context): Unit = Unit

    @Composable
    override fun Content(data: Unit) {
        val context = LocalContext.current
        val prefs = currentState<Preferences>()
        ScreenTimeWidgetContent(
            context = context,
            total = prefs[TotalMinutesKey],
            topLabel = prefs[TopLabelKey],
            topMinutes = prefs[TopMinutesKey],
        )
    }

    @Composable
    override fun PreviewContent() {
        ScreenTimeWidgetContent(
            context = LocalContext.current,
            total = PREVIEW_TOTAL_MINUTES,
            topLabel = "Example",
            topMinutes = PREVIEW_TOP_MINUTES,
        )
    }
}

@Composable
private fun ScreenTimeWidgetContent(
    context: Context,
    total: Long?,
    topLabel: String?,
    topMinutes: Long?,
) {
    val secondaryStyle =
        TextStyle(
            color = GlanceTheme.colors.onSurfaceVariant,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
    val subtitle =
        if (topLabel != null) {
            "$topLabel · ${topMinutes?.let { formatWidgetMinutes(it) } ?: "—"}"
        } else {
            "—"
        }
    Box(
        modifier =
            GlanceModifier
                .fillMaxSize()
                .background(GlanceTheme.colors.surface)
                .cornerRadius(20.dp)
                .padding(16.dp)
                .clickable(
                    actionStartActivity(
                        Intent(LocalContext.current, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        },
                    ),
                ),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = GlanceModifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = context.getString(R.string.range_today),
                style = secondaryStyle,
                maxLines = 1,
            )
            Text(
                text = total?.let { formatWidgetMinutes(it) } ?: "—",
                style =
                    TextStyle(
                        color = GlanceTheme.colors.onSurface,
                        fontSize = 28.sp,
                        textAlign = TextAlign.Center,
                    ),
                maxLines = 1,
            )
            Text(
                text = subtitle,
                style = secondaryStyle,
                maxLines = 1,
            )
        }
    }
}

private fun formatWidgetMinutes(minutes: Long): String =
    if (minutes < MINUTES_PER_HOUR) {
        "${minutes}m"
    } else {
        val hours = minutes / MINUTES_PER_HOUR
        val rem = minutes % MINUTES_PER_HOUR
        if (rem == 0L) "${hours}h" else "${hours}h ${rem}m"
    }

private const val MINUTES_PER_HOUR = 60L
private const val MILLIS_PER_MINUTE = 60_000L
private const val PREVIEW_TOTAL_MINUTES = 187L
private const val PREVIEW_TOP_MINUTES = 64L

/**
 * Widget total for a per-package usage map: null (usage access denied) stays
 * null so the widget renders its no-data dash, while a granted-but-empty map
 * is a real 0. Collapsing null to 0 would render denied as "0m".
 */
internal fun widgetTotalMinutes(byPackage: Map<String, Long>?): Long? = byPackage?.values?.sum()?.div(MILLIS_PER_MINUTE)

// No periodic refresh: content changes only when usage accrues, and the coordinator
// pushes an update on every reconcile that matters (see WidgetRefresh).

/** Glance widget receiver hosting the screen-time widget. */
class ScreenTimeGlanceWidgetReceiver :
    MaWidgetReceiver<ScreenTimeGlanceWidget>(
        widgetClass = ScreenTimeGlanceWidget::class,
        receiverClass = ScreenTimeGlanceWidgetReceiver::class,
        hourly = false,
        widgetFactory = ::ScreenTimeGlanceWidget,
    )

/**
 * Pushes fresh totals into the widget.
 *
 * Called from the coordinator after reconcile so the widget tracks timers, pauses and
 * wind-down without polling UsageStats on its own schedule.
 */
object WidgetRefresh {
    private val scope =
        CoroutineScope(
            SupervisorJob() +
                Dispatchers.IO +
                CoroutineExceptionHandler { _, throwable ->
                    Log.status(TAG, "widget refresh coroutine failed", throwable)
                },
        )
    private val lock = Any()
    private var activeRefresh: Job? = null

    @Suppress("TooGenericExceptionCaught")
    fun refresh(context: Context) {
        val app = context.applicationContext
        synchronized(lock) {
            activeRefresh?.cancel()
            activeRefresh =
                scope.launch {
                    UsageAccess.ensure(app)
                    val timers = AppTimers(app)
                    // Null means the usage-stats op is denied, not "nothing used yet":
                    // writing 0 would render denied as "0m" instead of the no-data dash.
                    val byPackage = timers.usageTodayByPackage()
                    val total = widgetTotalMinutes(byPackage)
                    val top = byPackage?.maxByOrNull { it.value }
                    val topLabel = top?.key?.let { labelFor(app, it) }
                    val topMinutes = (top?.value ?: 0L) / MILLIS_PER_MINUTE
                    try {
                        val manager = GlanceAppWidgetManager(app)
                        val widget = ScreenTimeGlanceWidget()
                        val ids = manager.getGlanceIds(ScreenTimeGlanceWidget::class.java)
                        for (id in ids) {
                            updateAppWidgetState(app, PreferencesGlanceStateDefinition, id) { prefs ->
                                prefs.toMutablePreferences().apply {
                                    // Denied (total == null): clear the key so the widget
                                    // falls back to its no-data dash, never a false "0m".
                                    if (total != null) {
                                        this[TotalMinutesKey] = total
                                    } else {
                                        remove(TotalMinutesKey)
                                    }
                                    if (topLabel != null) {
                                        this[TopLabelKey] = topLabel
                                        this[TopMinutesKey] = topMinutes
                                    } else {
                                        // No top app: clear the stale label/minutes so
                                        // a previous app does not survive this refresh.
                                        remove(TopLabelKey)
                                        remove(TopMinutesKey)
                                    }
                                }
                            }
                            widget.update(app, id)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // The widget host may be absent (headless MAOS builds); usage tracking must
                        // never depend on a home-screen widget rendering.
                        Log.status(TAG, "widget refresh skipped", e)
                    }
                }
        }
    }

    private fun labelFor(
        context: Context,
        packageName: String,
    ): String =
        runCatching {
            val info = context.packageManager.getApplicationInfo(packageName, 0)
            context.packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(packageName)
}
