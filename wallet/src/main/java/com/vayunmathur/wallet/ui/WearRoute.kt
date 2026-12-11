package com.vayunmathur.wallet.ui

/** Watch navigation destinations: the detail route carries the pass id, never selection state. */
sealed interface WearRoute {
    /** Pass list: upcoming first, expired dimmed. */
    data object PassList : WearRoute

    /** One pass with its fields and barcode, identified by its phone pass id. */
    data class PassDetail(
        val passId: String,
    ) : WearRoute
}
