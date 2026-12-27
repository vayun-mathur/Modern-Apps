package com.vayunmathur.wallet.platform

import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.LiveFlightStatus
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.PassFilter

/** Live flight lookup UI state for a boarding pass on the detail screen. */
data class FlightRefreshUiState(
    val isRefreshing: Boolean = false,
    val statusNote: FlightStatusNote = FlightStatusNote.NONE,
)

/** Inline note displayed below live flight status after a refresh attempt. */
enum class FlightStatusNote {
    NONE,
    OFFLINE,
    UNAVAILABLE,
}

/** State snapshot for [com.vayunmathur.wallet.ui.PassListScreen]. */
data class PassListUiState(
    val passes: List<Pass>,
    val searchQuery: String = "",
    val activeFilter: PassFilter = PassFilter.ALL,
    val hideExpired: Boolean = false,
    val selectedPassId: String? = null,
    val nowMs: Long = System.currentTimeMillis(),
)

/** Callback bundle for [com.vayunmathur.wallet.ui.PassListScreen]. */
data class PassListActions(
    val decodeFields: (String) -> List<PassField>,
    val onImport: () -> Unit,
    val onScanBarcode: () -> Unit = {},
    val onAddLoyaltyCard: () -> Unit = {},
    val onPassClick: (Pass) -> Unit,
    val onSearchQueryChange: (String) -> Unit = {},
    val onFilterChange: (PassFilter) -> Unit = {},
    val onHideExpiredChange: (Boolean) -> Unit = {},
    val onClearFilters: () -> Unit = {},
)

/** State snapshot for [com.vayunmathur.wallet.ui.PassDetailScreen]. */
data class PassDetailUiState(
    val pass: Pass?,
    val autoMaxBrightness: Boolean = true,
    val catalog: AviationCatalog = AviationCatalog.EMPTY,
    val flightRefresh: FlightRefreshUiState = FlightRefreshUiState(),
    val cachedFlightStatus: LiveFlightStatus? = null,
    val nowMs: Long = System.currentTimeMillis(),
)

/** Callback bundle for [com.vayunmathur.wallet.ui.PassDetailScreen]. */
data class PassDetailActions(
    val decodeFields: (String) -> List<PassField>,
    val onNavigateBack: () -> Unit,
    val onShare: (Pass) -> Unit,
    val onDelete: (Pass) -> Unit,
    val onTogglePin: (Pass) -> Unit = {},
    val onZoomBarcode: (Pass) -> Unit = {},
    val onEditLoyaltyCard: (Pass) -> Unit = {},
    val onEditNotes: (Pass) -> Unit = {},
    val onDuplicate: (Pass) -> Unit = {},
    val onToggleAutoBrightness: (Boolean) -> Unit = {},
    val onRefreshFlightStatus: (Pass, Int) -> Unit = { _, _ -> },
    val onCopyValue: (String, String) -> Unit = { _, _ -> },
)
