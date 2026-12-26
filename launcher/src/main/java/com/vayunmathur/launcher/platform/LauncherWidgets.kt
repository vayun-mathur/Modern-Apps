package com.vayunmathur.launcher.platform

import android.app.Application
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import androidx.lifecycle.viewModelScope
import com.vayunmathur.launcher.data.LauncherItemEntity
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.LauncherItemType
import com.vayunmathur.launcher.domain.toRaw
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The widget-picker and hosted-widget half of [LauncherViewModel], as `internal`
 * extensions so LauncherViewModel.kt stays under the FileLength limit. The
 * `WidgetPickerActions` overrides stay on the ViewModel and delegate here.
 */

/** Nominal cell size used only to turn a provider's minWidth/Height into a span. */
internal const val CELL_WIDTH_DP = 72
internal const val CELL_HEIGHT_DP = 88

/**
 * Enumerates every installed provider off the main thread, because querying AppWidgetManager and
 * loading each provider's label/description hits PackageManager binder IPC.
 */
internal fun LauncherViewModel.loadWidgetPicker() {
    widgetPickerJob?.cancel()
    val appsSnapshot = appsMonitor.apps.value
    val profiles = appsSnapshot.map { it.profileSerial }.distinct()
    if (profiles.isEmpty()) {
        widgetPickerState.value = widgetPickerState.value.copy(loading = false)
        applyWidgetQuery(widgetPickerState.value.query, emptyList())
        return
    }
    widgetPickerState.value = widgetPickerState.value.copy(loading = true)
    val spec = homeState.value.grid
    val app = getApplication<Application>()
    widgetPickerJob = viewModelScope.launch {
        val groups = withContext(Dispatchers.IO) {
            profiles
                .flatMap { serial ->
                    widgets.providers(appsMonitor.userFor(serial)).map { info ->
                        val (spanX, spanY) = widgets.spanFor(info, CELL_WIDTH_DP, CELL_HEIGHT_DP)
                        val label = runCatching { info.loadLabel(app.packageManager) }
                            .getOrNull().orEmpty()
                        val appLabel = appsSnapshot
                            .firstOrNull { it.componentName.packageName == info.provider.packageName }
                            ?.label
                            ?: info.provider.packageName
                        appLabel to WidgetEntry(
                            provider = info.provider.flattenToString(),
                            label = label,
                            description = runCatching {
                                info.loadDescription(app)?.toString()
                            }.getOrNull().orEmpty(),
                            spanX = spanX.coerceAtMost(spec.columns),
                            spanY = spanY.coerceAtMost(spec.rows),
                            profileSerial = serial,
                        )
                    }
                }
                .groupBy({ it.first }, { it.second })
                .map { (appLabel, entries) -> WidgetGroup(appLabel, entries.sortedBy { it.label }) }
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.appLabel })
        }
        applyWidgetQuery(widgetPickerState.value.query, groups, loading = false)
    }
}

internal fun LauncherViewModel.applyWidgetQuery(
    query: String,
    source: List<WidgetGroup>? = null,
    loading: Boolean? = null,
) {
    if (source != null) allWidgetGroups = source
    val trimmed = query.trim()
    val filtered = if (trimmed.isEmpty()) {
        allWidgetGroups
    } else {
        allWidgetGroups.mapNotNull { group ->
            if (group.appLabel.contains(trimmed, ignoreCase = true)) return@mapNotNull group
            val matches = group.widgets.filter { it.label.contains(trimmed, ignoreCase = true) }
            if (matches.isEmpty()) null else group.copy(widgets = matches)
        }
    }
    widgetPickerState.value = widgetPickerState.value.copy(
        query = query,
        groups = filtered,
        loading = loading ?: widgetPickerState.value.loading,
    )
}

internal fun LauncherViewModel.addWidgetEntry(entry: WidgetEntry) {
    val bridge = bridge ?: return
    val component = widgets.unflatten(entry.provider) ?: return
    val info = widgets.providers(appsMonitor.userFor(entry.profileSerial))
        .firstOrNull { it.provider == component }
    if (info == null) {
        AppMessages.show("${entry.label} is no longer available")
        return
    }
    // Closed before the bind flow starts, not after it finishes: the consent dialog is another
    // activity, and a sheet still up behind it would be what the user comes back to.
    closeWidgetPicker()
    widgets.add(
        provider = info,
        bridge = bridge,
        profileSerial = entry.profileSerial,
        onBound = { appWidgetId ->
            viewModelScope.launch {
                var persisted = false
                try {
                    repository.addToFirstVacantCell(
                        homeState.value.grid,
                        LauncherItemEntity(
                            itemType = LauncherItemType.APPWIDGET,
                            containerId = ContainerRef.Desktop.toRaw(),
                            spanX = entry.spanX,
                            spanY = entry.spanY,
                            title = entry.label,
                            packageName = component.packageName,
                            className = component.className,
                            profileSerial = entry.profileSerial,
                            appWidgetId = appWidgetId,
                            appWidgetProvider = entry.provider,
                        ),
                    )
                    persisted = true
                } finally {
                    if (!persisted) widgets.release(appWidgetId)
                }
            }
        },
        onCancelled = { AppMessages.show("${entry.label} was not added") },
    )
}

/** The hosted view for a placed widget, or null when the provider has gone away. */
internal fun LauncherViewModel.hostedWidgetView(appWidgetId: Int): AppWidgetHostView? {
    val info = widgets.providerInfo(appWidgetId) ?: return null
    return runCatching { widgets.createView(appWidgetId, info) }.getOrNull()
}

/** Checks provider resize capability via AppWidgetManager without allocating a HostView. */
internal fun LauncherViewModel.isWidgetResizable(appWidgetId: Int): Boolean {
    val info = widgets.providerInfo(appWidgetId) ?: return false
    return info.resizeMode != AppWidgetProviderInfo.RESIZE_NONE
}

