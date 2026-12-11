package com.vayunmathur.launcher.platform

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import androidx.lifecycle.viewModelScope
import com.vayunmathur.launcher.data.LauncherItemEntity
import com.vayunmathur.launcher.domain.CellRect
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.GridSpec
import com.vayunmathur.launcher.domain.LauncherItemType
import com.vayunmathur.launcher.domain.toRaw
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// ------------------------------------------------------------------
// ItemMenuActions / SettingsActions / misc bodies — moved from
// LauncherViewModel.kt (TooManyFunctions split); behavior identical.
// ------------------------------------------------------------------

internal fun LauncherViewModel.openItemMenuImpl(id: Long) {
    itemMenuJob?.cancel()
    itemMenuJob = null
    val entity = savedItems.firstOrNull { it.id == id }
    // Folder children are not on a page or in the hotseat, so the search has to reach into
    // folders too - a child's menu is opened by releasing it in place inside its folder.
    val onWorkspace = homeState.value.pages.values.flatten() + homeState.value.hotseat
    val item = (onWorkspace + onWorkspace.flatMap { it.children }).firstOrNull { it.id == id }
    if (entity == null || item == null) {
        itemMenuState.value = ItemMenuUiState()
        return
    }
    val key = item.key
    val entry = key?.let { appsMonitor.entryFor(it.componentName, it.profileSerial) }
    itemMenuState.value = ItemMenuUiState(
        item = item,
        shortcuts = emptyList(),
        canUninstall = item.canUninstall,
    )
    if (key != null && item.type == LauncherItemType.APPLICATION) {
        itemMenuJob = viewModelScope.launch {
            val (shortcuts, canUninstall) = withContext(Dispatchers.IO) {
                val loadedShortcuts = appsMonitor
                    .shortcuts(key.componentName.packageName, appsMonitor.userFor(key.profileSerial))
                    .filterNot { it.isPinned && it.id == item.shortcutId }
                    .mapNotNull { shortcut ->
                        val label = (shortcut.shortLabel ?: shortcut.longLabel)?.toString()
                            ?: return@mapNotNull null
                        ShortcutEntry(shortcut.id, label, shortcut.`package`, key.profileSerial)
                    }
                val uninstallable = entry != null && !entry.isWorkProfile && !isSystemAppImpl(entry)
                loadedShortcuts to uninstallable
            }
            if (itemMenuState.value.item?.id == id) {
                itemMenuState.value = itemMenuState.value.copy(
                    shortcuts = shortcuts,
                    canUninstall = canUninstall,
                )
            }
        }
    }
}

internal fun LauncherViewModel.openAppInfoImpl(item: WorkspaceItem) {
    val key = item.key ?: return
    val entry = appsMonitor.entryFor(key.componentName, key.profileSerial) ?: return
    if (!appsMonitor.startAppDetails(entry, null)) {
        AppMessages.show("Could not open app info for ${item.label}")
    }
}

internal fun LauncherViewModel.uninstallImpl(item: WorkspaceItem) {
    val key = item.key ?: return
    bridge?.requestUninstall(key.componentName.packageName)
}

internal fun LauncherViewModel.launchShortcutImpl(entry: ShortcutEntry) {
    val user = appsMonitor.userFor(entry.profileSerial)
    val shortcut = appsMonitor.shortcuts(entry.packageName, user)
        .firstOrNull { it.id == entry.shortcutId } ?: return
    if (!appsMonitor.startShortcut(shortcut, null)) {
        AppMessages.show("Could not open ${entry.label}")
    }
}

internal fun LauncherViewModel.pinShortcutToHomeImpl(entry: ShortcutEntry) {
    viewModelScope.launch {
        val row = pinnedShortcutRowImpl(entry) ?: return@launch
        repository.addToFirstVacantCell(homeState.value.grid, row)
    }
}

internal fun LauncherViewModel.addPendingShortcutToHomeImpl(
    shortcut: ShortcutEntry,
    screen: Int,
    rect: CellRect,
    displaced: Map<Long, CellRect>,
) {
    viewModelScope.launch {
        val row = pinnedShortcutRowImpl(shortcut) ?: return@launch
        repository.addAt(row, screen, rect, displaced)
    }
}

/**
 * The row for a shortcut, pinned with the system first.
 *
 * Pinned before persisted: an unpinned shortcut can be revoked by its app at any time, and a
 * row pointing at a revoked shortcut can never be launched.
 */
internal suspend fun LauncherViewModel.pinnedShortcutRowImpl(entry: ShortcutEntry): LauncherItemEntity? {
    val user = appsMonitor.userFor(entry.profileSerial)
    val shortcut = appsMonitor.shortcuts(entry.packageName, user)
        .firstOrNull { it.id == entry.shortcutId } ?: return null
    if (!appsMonitor.pinShortcut(shortcut)) {
        AppMessages.show("Could not add ${entry.label}")
        return null
    }
    return LauncherItemEntity(
        itemType = LauncherItemType.DEEP_SHORTCUT,
        containerId = ContainerRef.Desktop.toRaw(),
        title = entry.label,
        packageName = entry.packageName,
        className = shortcut.activity?.className,
        profileSerial = entry.profileSerial,
        shortcutId = entry.shortcutId,
    )
}

internal fun LauncherViewModel.setColumnsImpl(columns: Int) = changeGridImpl { it.copy(columns = columns) }

internal fun LauncherViewModel.setRowsImpl(rows: Int) = changeGridImpl { it.copy(rows = rows) }

internal fun LauncherViewModel.setHotseatSlotsImpl(slots: Int) = changeGridImpl { it.copy(hotseatSlots = slots) }

/**
 * Applies a grid change and re-lays the workspace out for it.
 *
 * The regrid runs before the new spec reaches the UI, so the home screen never renders
 * old coordinates against a new grid - which would briefly show items overlapping or
 * hanging off the edge.
 */
internal fun LauncherViewModel.changeGridImpl(transform: (GridSpec) -> GridSpec) {
    mutatedPrefKeys += KEY_COLUMNS
    mutatedPrefKeys += KEY_ROWS
    mutatedPrefKeys += KEY_HOTSEAT
    // Serialized under gridMutex: repository.regrid suspends before homeState.value updates, so
    // without a lock two back-to-back setters (columns then rows) would snapshot the same grid
    // and the second would silently undo the first.
    viewModelScope.launch {
        gridMutex.withLock {
            val next = transform(homeState.value.grid)
            repository.regrid(next)
            homeState.value = homeState.value.copy(grid = next)
            drawerState.value = drawerState.value.copy(columns = next.columns)
            settingsState.value = settingsState.value.copy(
                columns = next.columns,
                rows = next.rows,
                hotseatSlots = next.hotseatSlots,
            )
            ds.setLong(KEY_COLUMNS, next.columns.toLong())
            ds.setLong(KEY_ROWS, next.rows.toLong())
            ds.setLong(KEY_HOTSEAT, next.hotseatSlots.toLong())
        }
    }
}

internal fun LauncherViewModel.setShowLabelsImpl(show: Boolean) {
    mutatedPrefKeys += KEY_SHOW_LABELS
    settingsState.value = settingsState.value.copy(showLabels = show)
    homeState.value = homeState.value.copy(showLabels = show)
    drawerState.value = drawerState.value.copy(showLabels = show)
    viewModelScope.launch { ds.setBoolean(KEY_SHOW_LABELS, show) }
}

internal fun LauncherViewModel.setIconScaleImpl(scale: Float) {
    mutatedPrefKeys += KEY_ICON_SCALE
    val clamped = scale.coerceIn(LauncherViewModel.MIN_ICON_SCALE, LauncherViewModel.MAX_ICON_SCALE)
    settingsState.value = settingsState.value.copy(iconScale = clamped)
    homeState.value = homeState.value.copy(iconScale = clamped)
    drawerState.value = drawerState.value.copy(iconScale = clamped)
    viewModelScope.launch { ds.setDouble(KEY_ICON_SCALE, clamped.toDouble()) }
}

internal fun LauncherViewModel.setDrawerListLayoutImpl(list: Boolean) {
    mutatedPrefKeys += KEY_DRAWER_LIST_LAYOUT
    settingsState.value = settingsState.value.copy(drawerListLayout = list)
    drawerState.value = drawerState.value.copy(listLayout = list)
    viewModelScope.launch { ds.setBoolean(KEY_DRAWER_LIST_LAYOUT, list) }
}

internal fun LauncherViewModel.setDrawerTwoLineLabelsImpl(twoLine: Boolean) {
    mutatedPrefKeys += KEY_DRAWER_TWO_LINE
    settingsState.value = settingsState.value.copy(drawerTwoLineLabels = twoLine)
    drawerState.value = drawerState.value.copy(twoLineLabels = twoLine)
    viewModelScope.launch { ds.setBoolean(KEY_DRAWER_TWO_LINE, twoLine) }
}

internal fun LauncherViewModel.setAddAppsToHomeImpl(enabled: Boolean) {
    mutatedPrefKeys += KEY_ADD_APPS_TO_HOME
    settingsState.value = settingsState.value.copy(addAppsToHome = enabled)
    viewModelScope.launch { ds.setBoolean(KEY_ADD_APPS_TO_HOME, enabled) }
}

internal fun LauncherViewModel.pickWallpaperImpl() {
    bridge?.pickWallpaper()
}

internal fun LauncherViewModel.requestDefaultHomeImpl() {
    bridge?.requestHomeRole()
}

internal fun LauncherViewModel.refreshDefaultHomeImpl() {
    settingsState.value = settingsState.value.copy(isDefaultHome = isDefaultHomeImpl())
}

internal fun LauncherViewModel.isDefaultHomeImpl(): Boolean {
    val app = getApplication<android.app.Application>()
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val resolved = app.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
    return resolved?.activityInfo?.packageName == app.packageName
}

/** A locale change relabels and re-themes every icon, so nothing cached survives it. */
internal fun LauncherViewModel.onLocaleChangedImpl() {
    iconCache.clear()
    iconRevisionState.intValue += 1
    appsMonitor.refresh()
}

internal fun LauncherViewModel.setNotificationDotsImpl(enabled: Boolean) {
    mutatedPrefKeys += KEY_NOTIFICATION_DOTS
    settingsState.value = settingsState.value.copy(notificationDots = enabled)
    viewModelScope.launch { ds.setBoolean(KEY_NOTIFICATION_DOTS, enabled) }
    refreshNotificationDotsImpl()
    if (enabled && !com.vayunmathur.launcher.notifications.NotificationDotState.isGranted(getApplication())) {
        openNotificationListenerSettingsImpl()
    }
}
internal fun LauncherViewModel.openNotificationListenerSettingsImpl() {
    runCatching {
        val intent = Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        getApplication<android.app.Application>().startActivity(intent)
    }.onFailure { error ->
        Log.status("LauncherMenuOps", "open notification listener settings failed: ${error.message}")
        AppMessages.show("Could not open notification access settings")
    }
}
internal fun LauncherViewModel.setThemedIconsImpl(enabled: Boolean) {
    mutatedPrefKeys += KEY_THEMED_ICONS
    settingsState.value = settingsState.value.copy(themedIcons = enabled)
    iconCache.clear()
    iconRevisionState.intValue += 1
    viewModelScope.launch { ds.setBoolean(KEY_THEMED_ICONS, enabled) }
}

internal fun LauncherViewModel.hasNotificationDotImpl(packageName: String?): Boolean {
    if (packageName == null) return false
    val active = com.vayunmathur.launcher.notifications.NotificationDotState.packages.value
    return com.vayunmathur.launcher.domain.NotificationDots.shouldShow(
        enabled = settingsState.value.notificationDots,
        granted = settingsState.value.notificationListenerGranted,
        packageHasActive = packageName in active,
    )
}

/** Recompute dot flags on workspace + drawer from listener state. */
internal fun LauncherViewModel.refreshNotificationDotsImpl() {
    val ctx = getApplication<android.app.Application>()
    val granted = com.vayunmathur.launcher.notifications.NotificationDotState.isGranted(ctx)
    settingsState.value = settingsState.value.copy(notificationListenerGranted = granted)
    val active = com.vayunmathur.launcher.notifications.NotificationDotState.packages.value
    val enabled = settingsState.value.notificationDots
    fun dot(pkg: String?) = com.vayunmathur.launcher.domain.NotificationDots.shouldShow(
        enabled = enabled,
        granted = granted,
        packageHasActive = pkg != null && pkg in active,
    )
    fun WorkspaceItem.withDots(): WorkspaceItem = copy(
        notificationDot = dot(key?.componentName?.packageName),
        children = children.map { c -> c.copy(notificationDot = dot(c.key?.componentName?.packageName)) },
    )
    allApps = allApps.map { it.copy(notificationDot = dot(it.key.componentName.packageName)) }
    homeState.value = homeState.value.copy(
        pages = homeState.value.pages.mapValues { (_, items) -> items.map { it.withDots() } },
        hotseat = homeState.value.hotseat.map { it.withDots() },
    )
    drawerState.value = drawerState.value.copy(
        apps = drawerState.value.apps.map {
            it.copy(notificationDot = dot(it.key.componentName.packageName))
        },
        predictions = drawerState.value.predictions.map {
            it.copy(notificationDot = dot(it.key.componentName.packageName))
        },
    )
}
