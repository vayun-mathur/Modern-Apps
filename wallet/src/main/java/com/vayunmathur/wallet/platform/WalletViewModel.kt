package com.vayunmathur.wallet.platform

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.AviationCatalogLoader
import com.vayunmathur.wallet.data.IdentityPhotoFiles
import com.vayunmathur.wallet.data.ImportResult
import com.vayunmathur.wallet.data.LoyaltyCardDraft
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.data.PassBuilders
import com.vayunmathur.wallet.data.PkPassFiles
import com.vayunmathur.wallet.data.WalletPrefs
import com.vayunmathur.wallet.data.WalletRepository
import com.vayunmathur.wallet.domain.AamvaParser
import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.BcbpParser
import com.vayunmathur.wallet.domain.CardFilter
import com.vayunmathur.wallet.domain.IdentityFields
import com.vayunmathur.wallet.domain.PassFilter
import com.vayunmathur.wallet.domain.WalletBarcodeFormat
import com.vayunmathur.wallet.domain.orderPassesWithPins
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Outcome of scanning a barcode in Wallet: boarding pass, AAMVA driver's license, or card code. */
sealed interface BarcodeScanResolution {
    /** Saved an IATA BCBP boarding pass into Room. */
    data class BoardingPassSaved(
        val passId: String,
    ) : BarcodeScanResolution

    /** Parsed an ANSI AAMVA PDF417 driver's license ready to pre-fill the Identity editor. */
    data class DriversLicenseDetected(
        val fields: IdentityFields.DriversLicense,
    ) : BarcodeScanResolution

    /** Non-BCBP, non-AAMVA barcode routed to the structured card editor. */
    data class CardBarcode(
        val code: String,
        val format: WalletBarcodeFormat,
    ) : BarcodeScanResolution
}

/** Holds stored passes, structured cards, identity controller, filters, and opt-in live flight status. */
class WalletViewModel(
    app: Application,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(app) {
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    private val repository = WalletRepository.get(app)
    private val prefs = WalletPrefs.get(app)
    private val files = PkPassFiles(app, repository)
    private val ops = WalletPassOps(repository, files, ioDispatcher)

    /** Controller owning Identity document CRUD, biometric lock state, and app-private photo files. */
    val identity: WalletIdentityOps =
        WalletIdentityOps(app, repository, prefs, IdentityPhotoFiles(app), viewModelScope, ioDispatcher)

    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once Room emits the initial passes snapshot (even when empty). */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    val passes: StateFlow<List<Pass>> =
        repository
            .observePasses()
            .map {
                orderPassesWithPins(
                    it,
                    { p -> p.isPinned },
                    { p -> p.relevantDate },
                    { p -> p.expirationDate },
                    System.currentTimeMillis(),
                )
            }.onEach { _hasLoaded.value = true }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    private val _catalog = MutableStateFlow(AviationCatalog.EMPTY)
    val catalog: StateFlow<AviationCatalog> = _catalog.asStateFlow()

    val autoMaxBrightness: StateFlow<Boolean> =
        prefs.autoMaxBrightness.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), true)

    val hideExpired: StateFlow<Boolean> =
        prefs.hideExpired.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    val searchQuery: StateFlow<String> = savedStateHandle.getStateFlow(KEY_SEARCH_QUERY, "")
    val cardsSearchQuery: StateFlow<String> = savedStateHandle.getStateFlow(KEY_CARDS_SEARCH, "")

    val activeFilter: StateFlow<PassFilter> =
        savedStateHandle
            .getStateFlow(KEY_FILTER, PassFilter.ALL.name)
            .map { raw -> PassFilter.entries.firstOrNull { it.name == raw } ?: PassFilter.ALL }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), PassFilter.ALL)

    val activeCardFilter: StateFlow<CardFilter> =
        savedStateHandle
            .getStateFlow(KEY_CARDS_FILTER, CardFilter.ALL.name)
            .map { raw -> CardFilter.entries.firstOrNull { it.name == raw } ?: CardFilter.ALL }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), CardFilter.ALL)

    private val _flightRefreshByPassId = MutableStateFlow<Map<String, FlightRefreshUiState>>(emptyMap())
    val flightRefreshByPassId: StateFlow<Map<String, FlightRefreshUiState>> = _flightRefreshByPassId.asStateFlow()

    private val _importRequests = MutableStateFlow<List<Uri>>(emptyList())
    val importRequests: StateFlow<List<Uri>> = _importRequests.asStateFlow()

    val openPassId: StateFlow<String?> = savedStateHandle.getStateFlow(KEY_OPEN_PASS_ID, null)

    init {
        viewModelScope.launch {
            _catalog.value = withContext(ioDispatcher) { AviationCatalogLoader.load(getApplication()) }
        }
    }

    fun setPassFilters(
        query: String? = null,
        filter: PassFilter? = null,
        hideExpired: Boolean? = null,
    ) {
        if (query != null) savedStateHandle[KEY_SEARCH_QUERY] = query
        if (filter != null) savedStateHandle[KEY_FILTER] = filter.name
        if (hideExpired != null) viewModelScope.launch { prefs.setHideExpired(hideExpired) }
    }

    fun setCardFilters(
        query: String? = null,
        filter: CardFilter? = null,
    ) {
        if (query != null) savedStateHandle[KEY_CARDS_SEARCH] = query
        if (filter != null) savedStateHandle[KEY_CARDS_FILTER] = filter.name
    }

    fun setAutoMaxBrightness(enabled: Boolean) {
        viewModelScope.launch { prefs.setAutoMaxBrightness(enabled) }
    }

    fun requestOpenPass(id: String) {
        if (id.isNotBlank()) savedStateHandle[KEY_OPEN_PASS_ID] = id
    }

    /** Resolves a pending watch open-on-phone pass id once [hasLoaded] is true. */
    fun resolveOpenPass(
        hasLoaded: Boolean,
        passes: List<Pass>,
        onOpen: (String) -> Unit,
    ) {
        val target = openPassId.value ?: return
        if (!hasLoaded) return
        if (passes.any { it.id == target }) {
            onOpen(target)
        } else {
            AppMessages.show(getApplication<Application>().getString(R.string.pass_not_found))
        }
        savedStateHandle[KEY_OPEN_PASS_ID] = null
    }

    fun passFlow(id: String) = repository.observePass(id)

    fun decodeFields(text: String) = repository.decodeFields(text)

    fun decodeFlightStatus(text: String) = repository.decodeFlightStatus(text)

    /** Queues an external VIEW/SEND/file-picker URI for import. */
    fun requestImport(uris: List<Uri>) {
        if (uris.isNotEmpty()) _importRequests.value = _importRequests.value + uris
    }

    fun consumeImport(uri: Uri) {
        _importRequests.value = _importRequests.value - uri
        viewModelScope.launch {
            val app = getApplication<Application>()
            val message =
                runCatching {
                    when (val result = withContext(ioDispatcher) { files.importFromUri(uri) }) {
                        is ImportResult.Success ->
                            app.getString(
                                R.string.pass_added,
                                result.pass.description.ifBlank { result.pass.organizationName },
                            )
                        is ImportResult.Failure -> result.message
                    }
                }.getOrElse { e ->
                    if (e is CancellationException) throw e
                    Log.error(TAG, "unexpected failure importing pass", e)
                    app.getString(R.string.pass_import_failed)
                }
            AppMessages.show(message)
        }
    }

    /**
     * Auto-detects an IATA BCBP M1 boarding pass, an ANSI AAMVA PDF417 driver's license,
     * or falls back to the structured card editor.
     */
    fun handleScannedBarcode(
        rawText: String,
        format: WalletBarcodeFormat,
        onResolved: (BarcodeScanResolution) -> Unit,
    ) {
        val parsedBcbp = BcbpParser.parse(rawText, LocalDate.now())
        if (parsedBcbp != null) {
            viewModelScope.launch {
                val app = getApplication<Application>()
                val pass =
                    PassBuilders.fromBcbp(
                        boardingPass = parsedBcbp,
                        format = format,
                        catalog = ensureCatalog(app),
                        encodeFields = repository::encodeFields,
                        nowMs = System.currentTimeMillis(),
                    )
                withContext(ioDispatcher) { repository.upsertPass(pass) }
                AppMessages.show(app.getString(R.string.boarding_pass_added, pass.logoText))
                onResolved(BarcodeScanResolution.BoardingPassSaved(pass.id))
            }
            return
        }
        val parsedAamva = AamvaParser.parse(rawText)
        if (parsedAamva != null) {
            val licenseFields = parsedAamva.toDriversLicenseFields()
            identity.setPendingAamvaLicense(licenseFields)
            AppMessages.show(getApplication<Application>().getString(R.string.identity_aamva_scanned))
            onResolved(BarcodeScanResolution.DriversLicenseDetected(licenseFields))
            return
        }
        onResolved(BarcodeScanResolution.CardBarcode(rawText.trim(), format))
    }

    /** Saves a new or edited structured loyalty, gift, or membership card into Room. */
    fun saveLoyaltyCard(
        draft: LoyaltyCardDraft,
        onSaved: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val saved =
                withContext(ioDispatcher) {
                    val existing = draft.existingPassId?.let { repository.getPass(it) }
                    val entity =
                        PassBuilders.fromLoyaltyDraft(
                            draft,
                            existing,
                            repository::encodeFields,
                            System.currentTimeMillis(),
                        )
                    repository.upsertPass(entity)
                    entity
                }
            val msgRes =
                if (draft.existingPassId == null) R.string.loyalty_card_added else R.string.loyalty_card_updated
            AppMessages.show(app.getString(msgRes, saved.organizationName))
            onSaved(saved.id)
        }
    }

    fun togglePin(pass: Pass) {
        viewModelScope.launch {
            val next = !pass.isPinned
            withContext(ioDispatcher) { repository.setPinned(pass.id, next) }
            AppMessages.show(
                getApplication<Application>().getString(if (next) R.string.pass_pinned else R.string.pass_unpinned),
            )
        }
    }

    fun saveNotes(
        passId: String,
        notes: String,
    ) {
        viewModelScope.launch {
            withContext(ioDispatcher) { repository.updateNotes(passId, notes.trim()) }
            AppMessages.show(getApplication<Application>().getString(R.string.pass_notes_saved))
        }
    }

    fun duplicatePass(
        pass: Pass,
        onDuplicated: (String) -> Unit,
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val duplicated = ops.duplicatePass(app, pass)
            AppMessages.show(app.getString(R.string.pass_duplicated))
            onDuplicated(duplicated.id)
        }
    }

    /** Opt-in live flight status refresh for a boarding pass leg. */
    fun refreshFlightStatus(
        pass: Pass,
        legIndex: Int,
    ) {
        val parsed = BcbpParser.parse(pass.barcodeMessage, LocalDate.now()) ?: return
        val leg = parsed.legs.getOrNull(legIndex) ?: parsed.primaryLeg
        _flightRefreshByPassId.update { it + (pass.id to FlightRefreshUiState(isRefreshing = true)) }
        viewModelScope.launch {
            val app = getApplication<Application>()
            val nextState = ops.refreshFlightStatus(app, pass.id, leg)
            _flightRefreshByPassId.update { it + (pass.id to nextState) }
        }
    }

    fun deletePass(pass: Pass) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            runCatching {
                withContext(ioDispatcher) { files.deletePass(pass) }
            }.onSuccess {
                AppMessages.show(app.getString(R.string.pass_deleted))
            }.onFailure { e ->
                if (e is CancellationException) throw e
                Log.error(TAG, "failed deleting pass ${pass.id}", e)
                AppMessages.show(app.getString(R.string.pass_delete_failed))
            }
        }
    }

    fun sharePass(
        context: Context,
        pass: Pass,
    ) {
        viewModelScope.launch { ops.sharePass(context, pass) }
    }

    fun launchPassPicker(
        context: Context,
        launcher: ActivityResultLauncher<Array<String>>,
    ) = ops.launchPassPicker(context, launcher)

    fun copyValue(
        context: Context,
        label: String,
        value: String,
    ) = ops.copyValue(context, label, value)

    private suspend fun ensureCatalog(app: Application): AviationCatalog =
        _catalog.value.takeIf { it !== AviationCatalog.EMPTY }
            ?: withContext(ioDispatcher) { AviationCatalogLoader.load(app) }.also { _catalog.value = it }

    /** ViewModel constants. */
    companion object {
        private const val TAG = "WalletViewModel"
        private const val KEY_OPEN_PASS_ID = "open_pass_id"
        private const val KEY_SEARCH_QUERY = "search_query"
        private const val KEY_FILTER = "pass_filter"
        private const val KEY_CARDS_SEARCH = "cards_search"
        private const val KEY_CARDS_FILTER = "cards_filter"
        private const val STOP_TIMEOUT_MS = 5_000L
    }
}
