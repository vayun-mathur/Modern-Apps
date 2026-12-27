package com.vayunmathur.games.hub.ui.yuu

import com.vayunmathur.games.hub.data.YuuUiModel

/**
 * UI contract for the Yuu plaza tab.
 */
data class YuuListUiState(
    val yuus: List<YuuUiModel> = emptyList(),
    val profileYuuId: Long? = null,
)

/** Contract for Yuu plaza actions. */
interface YuuListActions {
    fun onCreate() {}

    fun onImportCode() {}

    fun onEdit(yuu: YuuUiModel) {}

    fun onDuplicate(yuu: YuuUiModel) {}

    fun onShareCode(yuu: YuuUiModel) {}

    fun onDelete(yuu: YuuUiModel) {}

    fun onSetAsProfile(yuu: YuuUiModel) {}

    fun onClearProfile() {}

    /** Shared constants and helpers for YuuListActions. */
    companion object {
        val Noop: YuuListActions = object : YuuListActions {}
    }
}
