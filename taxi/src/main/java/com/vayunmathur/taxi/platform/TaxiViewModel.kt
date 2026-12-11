package com.vayunmathur.taxi.platform

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.taxi.data.lyft.LyftTokenStore
import com.vayunmathur.taxi.data.lyft.PendingRideOffer
import com.vayunmathur.taxi.data.uber.UberSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Startup hydration owner for `:taxi`: reads local Lyft/Uber session and
 * pending-ride DataStores off the main thread before flipping [hasLoaded]
 * true (even when signed out or empty), so `Route.Loading` resolves without
 * flashing unhydrated empty or signed-out prompts.
 */
class TaxiViewModel(application: Application) : AndroidViewModel(application) {
    private val _hasLoaded = MutableStateFlow(false)

    /** Flips true once initial local Lyft/Uber DataStore state has been read. */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _lyftSignedIn = MutableStateFlow(false)

    /** Hydrated Lyft sign-in status from [LyftTokenStore]. */
    val lyftSignedIn: StateFlow<Boolean> = _lyftSignedIn.asStateFlow()

    private val _uberSignedIn = MutableStateFlow(false)

    /** Hydrated Uber sign-in status from [UberSession]. */
    val uberSignedIn: StateFlow<Boolean> = _uberSignedIn.asStateFlow()

    private val _pendingRide = MutableStateFlow<PendingRideOffer?>(null)

    /** Persisted pending Lyft ride offer read at startup, if any. */
    val pendingRide: StateFlow<PendingRideOffer?> = _pendingRide.asStateFlow()

    init {
        hydrateLocalState()
    }

    /** Re-reads local Lyft and Uber sign-in flags after sign-in or sign-out. */
    fun refreshAuth() {
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                val (lyft, uber) = withContext(Dispatchers.IO) {
                    LyftTokenStore(ctx).isSignedIn() to UberSession(ctx).isSignedIn()
                }
                _lyftSignedIn.value = lyft
                _uberSignedIn.value = uber
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.status(TAG, "Failed to refresh auth state", expected)
            }
        }
    }

    /** Updates the cached Lyft sign-in status directly after an in-app change. */
    fun setLyftSignedIn(signedIn: Boolean) {
        _lyftSignedIn.value = signedIn
    }

    private fun hydrateLocalState() {
        viewModelScope.launch {
            try {
                val ctx = getApplication<Application>()
                val (lyft, pending, uber) = withContext(Dispatchers.IO) {
                    val lyftStore = LyftTokenStore(ctx)
                    Triple(
                        lyftStore.isSignedIn(),
                        lyftStore.pendingRide(),
                        UberSession(ctx).isSignedIn(),
                    )
                }
                _lyftSignedIn.value = lyft
                _pendingRide.value = pending
                _uberSignedIn.value = uber
            } catch (e: CancellationException) {
                throw e
            } catch (expected: Exception) {
                Log.status(TAG, "Failed to hydrate local session state", expected)
            } finally {
                _hasLoaded.value = true
            }
        }
    }

    private companion object {
        private const val TAG = "TaxiViewModel"
    }
}
