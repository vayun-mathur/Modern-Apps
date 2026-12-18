package com.vayunmathur.launcher.platform

import android.graphics.drawable.Drawable

/** One row-app tile as the screen renders it. */
data class TvTile(
    val packageName: String,
    val label: String,
    val banner: Drawable?,
    val appIcon: Drawable?,
    val userInstalled: Boolean,
    /** Installed version, carried so bitmap memos can key on package+version. */
    val versionCode: Long = 0L,
    /**
     * Install update time, carried alongside [versionCode] so bitmap memos invalidate on
     * same-versionCode reinstalls too — the same stamp [TvArtCache] keys its Drawables on.
     */
    val lastUpdateTime: Long = 0L,
)

/** Stateless home-screen state, collected from [TvHomeViewModel]. */
data class TvHomeState(
    val rowApps: List<TvTile> = emptyList(),
    /** True when the MA App Store is installed (bottom-row "App Store" tile). */
    val showAppStore: Boolean = false,
    val hdmiInputs: List<TvHdmiInput> = emptyList(),
    /** The package being moved with the arrows, or null when not holding a tile. */
    val movingKey: String? = null,
    /**
     * True while reorder mode is armed. Armed persists across drops — only the Reorder
     * toggle or Back disarms. While armed, short-OK picks a tile up instead of opening it.
     */
    val reorderArmed: Boolean = false,
    /** Packages offered by the add menu (not on the row, by label). */
    val addCandidates: List<TvAppEntry> = emptyList(),
    /** Index the add menu replaces, or -1 to append. */
    val addReplacesIndex: Int = -1,
    /** The package the edit menu is open for, or null when closed. */
    val editingKey: String? = null,
    /** True while the add/replace picker is open (even when it has no candidates). */
    val showAddMenu: Boolean = false,
    val isDefaultHome: Boolean = false,
    val loading: Boolean = true,
    /** Package that last held focus, restored when HOME is shown again. */
    val lastFocusedPackage: String? = null,
    /** True when a system settings activity resolves; the Settings tile disables otherwise. */
    val systemSettingsAvailable: Boolean = false,
    /** All installed TV apps sorted by label, backing the in-launcher Search overlay. */
    val allInstalledApps: List<TvAppEntry> = emptyList(),
    /** True while the TV search overlay is open (triggered by KEYCODE_SEARCH). */
    val showSearch: Boolean = false,
    /** Live filter query inside the TV search overlay. */
    val searchQuery: String = "",
)

