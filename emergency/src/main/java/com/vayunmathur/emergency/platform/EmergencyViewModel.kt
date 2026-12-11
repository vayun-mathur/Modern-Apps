package com.vayunmathur.emergency.platform

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.vayunmathur.emergency.data.EmergencyRepository
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

private const val TAG = "EmergencyViewModel"

/** ViewModel backing the emergency info screens, combining stored info, grants and Health Connect state. */
class EmergencyViewModel(
    app: Application,
    private val savedStateHandle: SavedStateHandle,
) : AndroidViewModel(app),
    EmergencyActions {
    constructor(app: Application) : this(app, SavedStateHandle())

    private val repository = EmergencyRepository.get(app)
    private val healthConnect = HealthConnectMedical(app)
    private val loaded = MutableStateFlow(false)
    private val healthLoaded = MutableStateFlow(false)
    private val hasContactsAccess = MutableStateFlow(false)
    private val addFailed = MutableStateFlow(false)
    private val health = MutableStateFlow(HealthConnectMedicalState())
    private val ownerCandidates = MutableStateFlow(restoreOwnerCandidates(savedStateHandle))
    private val ownerPickFailed = MutableStateFlow(false)
    private val _state = MutableStateFlow(EmergencyUiState())
    private val _hasLoaded = MutableStateFlow(false)

    // Contact add/remove run as separate IO launches; without serialization
    // a slow add can publish its outcome after a later one, leaving
    // addFailed (and the stored list) describing the wrong action.
    private val contactMutex = Mutex()
    private var refreshJob: Job? = null
    private var healthRefreshJob: Job? = null

    val state: StateFlow<EmergencyUiState> = _state.asStateFlow()

    /**
     * Flips true once initial persisted emergency info and Health Connect medical
     * records have both finished loading, even when both are empty.
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                repository.info,
                loaded,
                healthLoaded,
                hasContactsAccess,
                addFailed,
                health,
                ownerCandidates,
                ownerPickFailed,
            ) { flows ->
                val info = flows[0] as com.vayunmathur.emergency.data.EmergencyInfo
                val ready = (flows[1] as Boolean) && (flows[2] as Boolean)
                EmergencyUiState(
                    info = info,
                    loading = !ready,
                    hasContactsAccess = flows[3] as Boolean,
                    addFailed = flows[4] as Boolean,
                    health = flows[5] as HealthConnectMedicalState,
                    ownerCandidates = flows[6] as OwnerPickCandidates?,
                    ownerPickFailed = flows[7] as Boolean,
                )
            }.collect { next ->
                _state.value = next
                if (!next.loading && !_hasLoaded.value) {
                    _hasLoaded.value = true
                }
            }
        }
        refresh()
    }

    internal fun setHasLoadedForTest(ready: Boolean) {
        _hasLoaded.value = ready
    }

    override fun refresh() {
        refreshJob?.cancel()
        refreshJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    hasContactsAccess.value = checkContactsGrant()
                    repository.load()
                } catch (e: SecurityException) {
                    Log.error(TAG, "failed to refresh emergency info", e)
                } catch (e: SQLiteException) {
                    Log.error(TAG, "failed to refresh emergency info", e)
                } catch (e: IllegalStateException) {
                    Log.error(TAG, "failed to refresh emergency info", e)
                } catch (e: IOException) {
                    Log.error(TAG, "failed to refresh emergency info", e)
                }
                loaded.value = true
            }
        refreshHealthConnect()
    }

    override fun refreshHealthConnect() {
        healthRefreshJob?.cancel()
        healthRefreshJob =
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val available = healthConnect.isAvailable()
                    if (!available) {
                        health.value = HealthConnectMedicalState(available = false)
                    } else if (!healthConnect.hasPermissions()) {
                        health.value = HealthConnectMedicalState(available = true, granted = false)
                    } else {
                        health.value =
                            HealthConnectMedicalState(
                                available = true,
                                granted = true,
                                allergies = healthConnect.readAllergies(),
                                medications = healthConnect.readCurrentMedications(),
                                conditions = healthConnect.readConditions(),
                            )
                    }
                } catch (e: SecurityException) {
                    Log.error(TAG, "failed to refresh Health Connect records", e)
                } catch (e: IllegalStateException) {
                    Log.error(TAG, "failed to refresh Health Connect records", e)
                } catch (e: IOException) {
                    Log.error(TAG, "failed to refresh Health Connect records", e)
                }
                healthLoaded.value = true
            }
    }

    override fun saveMedicalInfo(
        bloodType: String,
        organDonor: String,
    ) {
        viewModelScope.launch {
            try {
                repository.saveMedicalInfo(bloodType, organDonor)
            } catch (e: SecurityException) {
                Log.error(TAG, "failed to save medical info", e)
            } catch (e: IllegalStateException) {
                Log.error(TAG, "failed to save medical info", e)
            }
        }
    }

    override fun pickOwner(contactUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val identity = OwnerIdentityReader(getApplication()).read(contactUri)
                if (identity == null || identity.name.isBlank()) {
                    ownerPickFailed.value = true
                    return@launch
                }
                ownerPickFailed.value = false
                when {
                    identity.addresses.isEmpty() ->
                        repository.saveOwnerIdentity(identity.name, "")
                    identity.addresses.size == 1 ->
                        repository.saveOwnerIdentity(identity.name, identity.addresses[0])
                    else ->
                        setOwnerCandidates(OwnerPickCandidates(identity.name, identity.addresses))
                }
            } catch (e: SecurityException) {
                Log.error(TAG, "failed to pick owner identity", e)
                ownerPickFailed.value = true
            } catch (e: SQLiteException) {
                Log.error(TAG, "failed to pick owner identity", e)
                ownerPickFailed.value = true
            } catch (e: IllegalStateException) {
                Log.error(TAG, "failed to pick owner identity", e)
                ownerPickFailed.value = true
            }
        }
    }

    override fun confirmOwnerAddress(address: String) {
        val candidates = ownerCandidates.value ?: return
        setOwnerCandidates(null)
        viewModelScope.launch {
            try {
                repository.saveOwnerIdentity(candidates.name, address)
            } catch (e: SecurityException) {
                Log.error(TAG, "failed to save confirmed owner address", e)
            } catch (e: IllegalStateException) {
                Log.error(TAG, "failed to save confirmed owner address", e)
            }
        }
    }

    override fun dismissOwnerPick() {
        setOwnerCandidates(null)
    }

    override fun clearOwnerPickFailed() {
        ownerPickFailed.value = false
    }

    override fun addContact(phoneUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            contactMutex.withLock {
                try {
                    addFailed.value = !repository.addContact(phoneUri)
                } catch (e: SecurityException) {
                    Log.error(TAG, "failed to add emergency contact", e)
                    addFailed.value = true
                } catch (e: SQLiteException) {
                    Log.error(TAG, "failed to add emergency contact", e)
                    addFailed.value = true
                } catch (e: IllegalStateException) {
                    Log.error(TAG, "failed to add emergency contact", e)
                    addFailed.value = true
                }
            }
        }
    }

    override fun removeContact(phoneUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            contactMutex.withLock {
                try {
                    repository.removeContact(phoneUri)
                } catch (e: SecurityException) {
                    Log.error(TAG, "failed to remove emergency contact", e)
                } catch (e: IllegalStateException) {
                    Log.error(TAG, "failed to remove emergency contact", e)
                }
            }
        }
    }

    override fun clearAddFailed() {
        addFailed.value = false
    }

    private fun setOwnerCandidates(candidates: OwnerPickCandidates?) {
        ownerCandidates.value = candidates
        if (candidates == null) {
            savedStateHandle.remove<String>(STATE_OWNER_NAME)
            savedStateHandle.remove<ArrayList<String>>(STATE_OWNER_ADDRESSES)
        } else {
            savedStateHandle[STATE_OWNER_NAME] = candidates.name
            savedStateHandle[STATE_OWNER_ADDRESSES] = ArrayList(candidates.addresses)
        }
    }

    private fun checkContactsGrant(): Boolean =
        getApplication<Application>().checkSelfPermission(Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    private companion object {
        private const val STATE_OWNER_NAME = "owner_candidates_name"
        private const val STATE_OWNER_ADDRESSES = "owner_candidates_addresses"

        private fun restoreOwnerCandidates(handle: SavedStateHandle): OwnerPickCandidates? {
            val name = handle.get<String>(STATE_OWNER_NAME)?.takeIf { it.isNotBlank() } ?: return null
            val addresses =
                handle.get<ArrayList<String>>(STATE_OWNER_ADDRESSES)?.filter { it.isNotBlank() }
                    ?: return null
            if (addresses.size < 2) return null
            return OwnerPickCandidates(name = name, addresses = addresses)
        }
    }
}
