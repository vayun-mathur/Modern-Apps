package com.vayunmathur.launcher.platform

import androidx.compose.ui.graphics.ImageBitmap
import com.vayunmathur.launcher.domain.CellRect
import com.vayunmathur.launcher.domain.ContainerRef
import com.vayunmathur.launcher.domain.GridSpec

/**
 * Per-instance delegate for [LauncherViewModel]'s UI-contract action interfaces.
 *
 * Scoped to one [LauncherViewModel] instance rather than process-wide singletons so
 * cleared ViewModels are never retained statically and sibling instances never
 * overwrite each other's bindings.
 */
@Suppress("TooManyFunctions")
internal class LauncherOpsDelegate :
    HomeActions,
    DrawerActions,
    FolderActions,
    ItemMenuActions,
    WidgetPickerActions,
    SettingsActions,
    IconLoader {

    private var bound: LauncherViewModel? = null

    fun bind(vm: LauncherViewModel) {
        bound = vm
    }

    private fun vm(): LauncherViewModel = bound ?: error("LauncherOpsDelegate not bound")

    // HomeActions
    override fun launch(item: WorkspaceItem, left: Int, top: Int, right: Int, bottom: Int) =
        vm().launchImpl(item, left, top, right, bottom)
    override fun commitMove(
        id: Long,
        container: ContainerRef,
        screen: Int,
        rect: CellRect,
        rank: Int,
        displaced: Map<Long, CellRect>,
    ) = vm().commitMoveImpl(id, container, screen, rect, rank, displaced)
    override fun mergeIntoFolder(targetId: Long, draggedId: Long) =
        vm().mergeIntoFolderImpl(targetId, draggedId)
    override fun uninstallItem(id: Long) = vm().uninstallItemImpl(id)
    override fun openItemInfo(id: Long) = vm().openItemInfoImpl(id)
    override fun addPendingToHome(
        key: ComponentKey,
        screen: Int,
        rect: CellRect,
        displaced: Map<Long, CellRect>,
    ) = vm().addPendingToHomeImpl(key, screen, rect, displaced)
    override fun addPendingToHotseat(key: ComponentKey, slot: Int) =
        vm().addPendingToHotseatImpl(key, slot)
    override fun addPendingShortcutToHome(
        shortcut: ShortcutEntry,
        screen: Int,
        rect: CellRect,
        displaced: Map<Long, CellRect>,
    ) = vm().addPendingShortcutToHomeImpl(shortcut, screen, rect, displaced)
    override fun remove(id: Long) = vm().removeImpl(id)
    override fun setWallpaperBlurred(blurred: Boolean) = vm().setWallpaperBlurredImpl(blurred)
    override fun expandNotificationShade() = vm().expandNotificationShadeImpl()
    override fun resizeItem(id: Long, rect: CellRect, displaced: Map<Long, CellRect>) =
        vm().resizeItemImpl(id, rect, displaced)

    // DrawerActions
    override fun setQuery(query: String) = vm().applyDrawerQuery(query)
    override fun launchApp(key: ComponentKey, left: Int, top: Int, right: Int, bottom: Int) =
        vm().launchAppImpl(key, left, top, right, bottom)
    override fun setWorkPaused(paused: Boolean) = vm().setWorkPausedImpl(paused)

    // FolderActions
    override fun rename(id: Long, title: String) = vm().renameImpl(id, title)
    override fun launchChild(item: WorkspaceItem, left: Int, top: Int, right: Int, bottom: Int) =
        vm().launchChildImpl(item, left, top, right, bottom)
    override fun reorderInFolder(folderId: Long, itemId: Long, rank: Int) =
        vm().reorderInFolderImpl(folderId, itemId, rank)

    // ItemMenuActions
    override fun openAppInfo(item: WorkspaceItem) = vm().openAppInfoImpl(item)
    override fun uninstall(item: WorkspaceItem) = vm().uninstallImpl(item)
    override fun launchShortcut(entry: ShortcutEntry) = vm().launchShortcutImpl(entry)
    override fun pinShortcutToHome(entry: ShortcutEntry) = vm().pinShortcutToHomeImpl(entry)

    // WidgetPickerActions
    override fun setWidgetQuery(query: String) = vm().applyWidgetQuery(query)
    override fun addWidget(entry: WidgetEntry) = vm().addWidgetEntry(entry)
    override fun openWidgetPicker() {
        vm().widgetPickerState.value = vm().widgetPickerState.value.copy(open = true, query = "")
        vm().loadWidgetPicker()
    }
    override fun closeWidgetPicker() {
        vm().widgetPickerState.value = vm().widgetPickerState.value.copy(open = false, query = "")
    }

    // SettingsActions
    override fun setColumns(columns: Int) = vm().setColumnsImpl(columns)
    override fun setRows(rows: Int) = vm().setRowsImpl(rows)
    override fun setHotseatSlots(slots: Int) = vm().setHotseatSlotsImpl(slots)
    override fun setShowLabels(show: Boolean) = vm().setShowLabelsImpl(show)
    override fun setIconScale(scale: Float) = vm().setIconScaleImpl(scale)
    override fun setDrawerListLayout(list: Boolean) = vm().setDrawerListLayoutImpl(list)
    override fun setDrawerTwoLineLabels(twoLine: Boolean) = vm().setDrawerTwoLineLabelsImpl(twoLine)
    override fun setAddAppsToHome(enabled: Boolean) = vm().setAddAppsToHomeImpl(enabled)
    override fun setNotificationDots(enabled: Boolean) = vm().setNotificationDotsImpl(enabled)
    override fun openNotificationListenerSettings() = vm().openNotificationListenerSettingsImpl()
    override fun setThemedIcons(enabled: Boolean) = vm().setThemedIconsImpl(enabled)
    override fun pickWallpaper() = vm().pickWallpaperImpl()
    override fun requestDefaultHome() = vm().requestDefaultHomeImpl()

    // IconLoader
    override val iconRevision: Int get() = vm().iconRevisionState.intValue
    override fun appIcon(key: ComponentKey): ImageBitmap? = vm().appIconImpl(key)
    override fun shortcutIcon(
        packageName: String,
        shortcutId: String,
        profileSerial: Long,
    ): ImageBitmap? = vm().shortcutIconImpl(packageName, shortcutId, profileSerial)
    override fun widgetPreview(provider: String, profileSerial: Long): ImageBitmap? =
        vm().widgetPreviewImpl(provider, profileSerial)
}

/** Shared grid mutation used by settings callers and device tests. */
internal fun LauncherViewModel.changeGridForSettings(transform: (GridSpec) -> GridSpec) =
    changeGridImpl(transform)
