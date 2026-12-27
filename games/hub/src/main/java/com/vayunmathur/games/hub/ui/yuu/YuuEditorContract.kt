package com.vayunmathur.games.hub.ui.yuu

import com.vayunmathur.games.hub.data.entities.YuuFaceConfig

/** Yuu Studio creator categories, in rail order. */
enum class YuuCategory {
    Face,
    Hair,
    Eyes,
    Mouth,
    Accessories,
    Outfit,
}

/**
 * UI contract for the Yuu Studio creator. The screen holds draft [initialConfig] + [initialName]
 * locally while editing; [YuuEditorActions.onSave] persists via the ViewModel and
 * [YuuEditorActions.onDismiss] closes.
 */
data class YuuEditorUiState(
    val editingId: Long? = null,
    val initialName: String = "",
    val initialConfig: YuuFaceConfig = YuuFaceConfig.DEFAULT,
)

/** Contract for Yuu Studio editor actions. */
interface YuuEditorActions {
    fun onSave(
        name: String,
        config: YuuFaceConfig,
    ) {}

    fun onDismiss() {}

    /** Shared constants and helpers for YuuEditorActions. */
    companion object {
        val Noop: YuuEditorActions = object : YuuEditorActions {}
    }
}
