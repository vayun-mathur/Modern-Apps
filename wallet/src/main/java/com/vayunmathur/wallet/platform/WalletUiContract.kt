package com.vayunmathur.wallet.platform

import com.vayunmathur.wallet.data.IdentityDocument
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.CardCategory
import com.vayunmathur.wallet.domain.CardFilter
import com.vayunmathur.wallet.domain.IdentityCategory
import com.vayunmathur.wallet.domain.LiveFlightStatus
import com.vayunmathur.wallet.domain.PassField
import com.vayunmathur.wallet.domain.PassFilter
import java.io.File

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

/** State snapshot for [com.vayunmathur.wallet.ui.CardsListScreen]. */
data class CardsListUiState(
    val cards: List<Pass>,
    val searchQuery: String = "",
    val activeFilter: CardFilter = CardFilter.ALL,
    val selectedPassId: String? = null,
    val nowMs: Long = System.currentTimeMillis(),
)

/** Callback bundle for [com.vayunmathur.wallet.ui.CardsListScreen]. */
data class CardsListActions(
    val decodeFields: (String) -> List<PassField>,
    val onCardClick: (Pass) -> Unit,
    val onScanBarcode: () -> Unit = {},
    val onAddCard: (CardCategory) -> Unit = {},
    val onSearchQueryChange: (String) -> Unit = {},
    val onFilterChange: (CardFilter) -> Unit = {},
    val onClearFilters: () -> Unit = {},
)

/** State snapshot for [com.vayunmathur.wallet.ui.IdentityListScreen]. */
data class IdentityListUiState(
    val documents: List<IdentityDocument>,
    val searchQuery: String = "",
    val activeCategory: IdentityCategory = IdentityCategory.ALL,
    val lockEnabled: Boolean = true,
    val isUnlocked: Boolean = false,
    val deviceCanAuthenticate: Boolean = true,
    val selectedDocumentId: String? = null,
    val nowMs: Long = System.currentTimeMillis(),
)

/** Callback bundle for [com.vayunmathur.wallet.ui.IdentityListScreen]. */
data class IdentityListActions(
    val onDocumentClick: (IdentityDocument) -> Unit,
    val onAddDocument: () -> Unit = {},
    val onUnlockClick: () -> Unit = {},
    val onLockNow: () -> Unit = {},
    val onToggleLockPreference: (Boolean) -> Unit = {},
    val onSearchQueryChange: (String) -> Unit = {},
    val onCategoryChange: (IdentityCategory) -> Unit = {},
    val onClearFilters: () -> Unit = {},
)

/** State snapshot for [com.vayunmathur.wallet.ui.IdentityDetailScreen]. */
data class IdentityDetailUiState(
    val document: IdentityDocument?,
    val lockEnabled: Boolean = true,
    val nowMs: Long = System.currentTimeMillis(),
)

/** Callback bundle for [com.vayunmathur.wallet.ui.IdentityDetailScreen]. */
data class IdentityDetailActions(
    val onNavigateBack: () -> Unit,
    val onEdit: (IdentityDocument) -> Unit = {},
    val onDelete: (IdentityDocument) -> Unit = {},
    val onTogglePin: (IdentityDocument) -> Unit = {},
    val onLockNow: () -> Unit = {},
    val onCopyValue: (String, String) -> Unit = { _, _ -> },
    val resolvePhotoFile: (String) -> File? = { null },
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
