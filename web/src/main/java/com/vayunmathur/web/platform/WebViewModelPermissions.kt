package com.vayunmathur.web.platform

import com.vayunmathur.library.log.Log
import com.vayunmathur.web.data.SitePermission
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "WebViewModelPermissions"

// ---- Site permissions ----

fun WebViewModel.requestWebPermission(
    origin: String,
    types: List<SitePermissionType>,
    grant: (List<SitePermissionType>) -> Unit,
    deny: () -> Unit
) {
    if (incognito) {
        deny()
        return
    }
    scope.launch(Dispatchers.IO) {
        runCatching {
            val saved = repository.permissions.byOrigin(origin)
            val (toAsk, preGranted) = partitionSavedPermissions(saved, types)
            if (toAsk.isEmpty()) {
                withContext(Dispatchers.Main) {
                    if (preGranted.isNotEmpty()) grant(preGranted) else deny()
                }
                return@runCatching
            }

            withContext(Dispatchers.Main) {
                pendingPermissionPrompt?.onCancel?.invoke()
                pendingPermissionPrompt = PermissionPrompt(
                    origin = origin,
                    types = toAsk,
                    onGrant = { grantedNow ->
                        persistPermission(origin, grantedNow, toAsk)
                        grant(preGranted + grantedNow)
                    },
                    onDeny = {
                        persistPermission(origin, emptyList(), toAsk)
                        if (preGranted.isNotEmpty()) grant(preGranted) else deny()
                    },
                    onCancel = deny,
                )
            }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "requestWebPermission failed", e)
            withContext(Dispatchers.Main) { deny() }
        }
    }
}

private fun partitionSavedPermissions(
    saved: SitePermission?,
    types: List<SitePermissionType>,
): Pair<List<SitePermissionType>, List<SitePermissionType>> {
    if (saved == null) return types to emptyList()
    val determined = types.mapNotNull { t ->
        when (t) {
            SitePermissionType.CAMERA -> saved.cameraAllowed?.let { t to it }
            SitePermissionType.MICROPHONE -> saved.microphoneAllowed?.let { t to it }
            SitePermissionType.LOCATION -> saved.locationAllowed?.let { t to it }
            SitePermissionType.NOTIFICATIONS -> saved.notificationsAllowed?.let { t to it }
        }
    }
    val grantedFromSaved = determined.filter { it.second }.map { it.first }
    val remaining = types.filter { type -> determined.none { it.first == type } }
    return remaining to grantedFromSaved
}

internal fun WebViewModel.persistPermission(
    origin: String,
    granted: List<SitePermissionType>,
    requested: List<SitePermissionType>,
) {
    if (incognito) return
    scope.launch(Dispatchers.IO) {
        runCatching {
            val existing = repository.permissions.byOrigin(origin) ?: SitePermission(origin = origin)
            var updated = existing
            requested.forEach { t ->
                val isGranted = t in granted
                updated = when (t) {
                    SitePermissionType.CAMERA -> updated.copy(cameraAllowed = isGranted)
                    SitePermissionType.MICROPHONE -> updated.copy(microphoneAllowed = isGranted)
                    SitePermissionType.LOCATION -> updated.copy(locationAllowed = isGranted)
                    SitePermissionType.NOTIFICATIONS -> updated.copy(notificationsAllowed = isGranted)
                }
            }
            repository.permissions.upsert(updated.copy(updatedAt = System.currentTimeMillis()))
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "persistPermission failed", e)
        }
    }
}

fun WebViewModel.clearPermissionPrompt() { pendingPermissionPrompt = null }

fun WebViewModel.requestGeolocation(origin: String, onAllow: () -> Unit, onDeny: () -> Unit) {
    if (incognito) {
        onDeny()
        return
    }
    scope.launch(Dispatchers.IO) {
        runCatching {
            val saved = repository.permissions.byOrigin(origin)
            when (saved?.locationAllowed) {
                true -> { withContext(Dispatchers.Main) { onAllow() }; return@runCatching }
                false -> { withContext(Dispatchers.Main) { onDeny() }; return@runCatching }
                null -> {}
            }
            withContext(Dispatchers.Main) {
                pendingGeolocationPrompt?.third?.invoke()
                pendingGeolocationPrompt = Triple(origin, onAllow, onDeny)
            }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "requestGeolocation failed", e)
            withContext(Dispatchers.Main) { onDeny() }
        }
    }
}

fun WebViewModel.grantGeolocation() {
    pendingGeolocationPrompt?.let { (orig, allow, _) ->
        persistPermission(orig, listOf(SitePermissionType.LOCATION), listOf(SitePermissionType.LOCATION))
        allow()
    }
    pendingGeolocationPrompt = null
}

fun WebViewModel.denyGeolocation() {
    pendingGeolocationPrompt?.let { (orig, _, deny) ->
        persistPermission(orig, emptyList(), listOf(SitePermissionType.LOCATION))
        deny()
    }
    pendingGeolocationPrompt = null
}

fun WebViewModel.revokePermission(origin: String, type: SitePermissionType) {
    scope.launch(Dispatchers.IO) {
        runCatching {
            val existing = repository.permissions.byOrigin(origin) ?: return@runCatching
            val updated = when (type) {
                SitePermissionType.CAMERA -> existing.copy(cameraAllowed = null)
                SitePermissionType.MICROPHONE -> existing.copy(microphoneAllowed = null)
                SitePermissionType.LOCATION -> existing.copy(locationAllowed = null)
                SitePermissionType.NOTIFICATIONS -> existing.copy(notificationsAllowed = null)
            }
            if (updated.hasNoDecisions) {
                repository.permissions.delete(updated)
            } else {
                repository.permissions.upsert(updated.copy(updatedAt = System.currentTimeMillis()))
            }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "revokePermission failed", e)
        }
    }
}

private val SitePermission.hasNoDecisions: Boolean
    get() = cameraAllowed == null &&
        microphoneAllowed == null &&
        locationAllowed == null &&
        notificationsAllowed == null
