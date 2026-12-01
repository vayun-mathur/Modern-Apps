package com.vayunmathur.library.widgets

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.glance.GlanceId
import androidx.glance.appwidget.AppWidgetId
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.text.Text
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SnapshotStateWidget : MaWidget<String>() {
    companion object {
        @Volatile var loads = 0

        fun resetCounts() {
            loads = 0
        }
    }

    override suspend fun loadData(context: Context, id: GlanceId): String {
        loads++
        return "load-$loads"
    }

    override fun previewData(context: Context): String = "preview-data"

    @Composable override fun Content(data: String) {
        Text(data)
    }
}

class SnapshotStateReceiver : MaWidgetReceiver<SnapshotStateWidget>(
    widgetClass = SnapshotStateWidget::class,
    receiverClass = SnapshotStateReceiver::class,
    hourly = false,
    previews = false,
    widgetFactory = ::SnapshotStateWidget,
)

@RunWith(RobolectricTestRunner::class)
class WidgetsUpdateStateTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        runCatching { WorkManagerTestInitHelper.initializeTestWorkManager(context) }
    }

    @Test fun updateWidgetStateStoresStateAndRecomposesPlacedWidget() = runBlocking {
        val widgetId = AppWidgetId(909)
        // Register the receiver as an installed provider with one bound
        // widget id, the placement GlanceAppWidgetManager looks up.
        val component = ComponentName(context, SnapshotStateReceiver::class.java)
        val info = AppWidgetProviderInfo().apply { provider = component }
        val shadow = Shadows.shadowOf(AppWidgetManager.getInstance(context))
        shadow.addInstalledProvider(info)
        shadow.bindAppWidgetId(widgetId.appWidgetId, component)
        shadow.putWidgetInfo(widgetId.appWidgetId, info)
        SnapshotStateWidget.resetCounts()

        updateWidgetState(
            context, SnapshotStateWidget::class, "snapshot_key",
            listOf("s1"), ListSerializer(String.serializer()),
        )

        // Glance renders through its session asynchronously: drain it.
        var waited = 0
        while (SnapshotStateWidget.loads == 0 && waited < 100) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(50)
            waited++
        }

        // The new state must be stored for the placed widget...
        val prefs = getAppWidgetState(context, JsonPreferencesStateDefinition, widgetId)
        assertEquals(listOf("s1"), readWidgetState(prefs, "snapshot_key", ListSerializer(String.serializer())))
        // ...and storing it must re-render the widget from a fresh snapshot,
        // not leave the previous composition in place until a later update.
        assertTrue(SnapshotStateWidget.loads > 0, "updateWidgetState did not trigger a widget update")
    }
}
