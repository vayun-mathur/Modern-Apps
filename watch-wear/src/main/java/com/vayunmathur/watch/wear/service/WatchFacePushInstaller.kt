package com.vayunmathur.watch.wear.service

import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import androidx.core.content.ContextCompat
import androidx.wear.watchfacepush.WatchFacePushManager
import androidx.wear.watchfacepush.WatchFacePushManagerFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject

/** One Watch Face Push face: a validated WFF APK bundled with the Watch app. */
data class WatchFacePushFace(
    val slug: String,
    val label: String,
    val packageName: String,
    val apkAsset: String,
)

/**
 * Watch Face Push delivery for the faces in `watch-faces/`.
 *
 * The APKs are not installed as standalone packages: the Push API
 * (`androidx.wear.watchfacepush`) requires packages named
 * `com.vayunmathur.watch.watchfacepush.<name>` and a validation token
 * bound to the exact APK bytes. Both ship with this app: the APKs and
 * `tokens.json` are bundled from `watch-faces/apks/` at build time
 * (see `watch-wear/build.gradle.kts`). Tapping a face adds it (or
 * updates its existing slot) and then sets it active; pushed faces
 * appear in the system carousel alongside Play faces.
 */
object WatchFacePushInstaller {
    // watch-faces/apks/ is bundled as the asset root (watch-wear/build.gradle.kts).
    const val TOKENS_ASSET = "tokens.json"
    const val SET_ACTIVE_PERMISSION = "com.google.wear.permission.SET_PUSHED_WATCH_FACE_AS_ACTIVE"
    private const val REQUEST_SET_ACTIVE = 0xFACE

    data class State(
        val supported: Boolean = false,
        val installedPackages: Set<String> = emptySet(),
        val activePackage: String = "",
        val busySlug: String = "",
        val message: String = "",
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    @Volatile private var appContext: Context? = null
    @Volatile private var manager: WatchFacePushManager? = null

    fun start(context: Context) {
        appContext = context.applicationContext
        refresh()
    }

    fun refresh() {
        val context = appContext ?: return
        scope.launch {
            runCatching {
                if (!WatchFacePushManagerFactory.isSupported()) {
                    _state.value = _state.value.copy(supported = false)
                    return@launch
                }
                val manager = manager(context)
                val response = manager.listWatchFaces()
                val installed = response.installedWatchFaceDetails.map { it.packageName }.toSet()
                val active = response.installedWatchFaceDetails
                    .firstOrNull { runCatching { manager.isWatchFaceActive(it.packageName) }.getOrDefault(false) }
                    ?.packageName.orEmpty()
                _state.value = _state.value.copy(
                    supported = true,
                    installedPackages = installed,
                    activePackage = active,
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(message = error.message ?: "Watch Face Push unavailable")
            }
        }
    }

    /** Add (or update) the face, then set it active. Requests the set-active permission if needed. */
    fun installAndActivate(activity: Activity, face: WatchFacePushFace) {
        if (!WatchFacePushManagerFactory.isSupported()) return
        if (_state.value.busySlug.isNotEmpty()) return
        if (
            ContextCompat.checkSelfPermission(activity, SET_ACTIVE_PERMISSION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            activity.requestPermissions(arrayOf(SET_ACTIVE_PERMISSION), REQUEST_SET_ACTIVE)
            _state.value = _state.value.copy(message = "Grant permission, then tap again")
            return
        }
        val context = activity.applicationContext
        appContext = context
        _state.value = _state.value.copy(busySlug = face.slug, message = "")
        scope.launch {
            runCatching {
                val manager = manager(context)
                val token = token(context, face)
                val file = copyAsset(context, face)
                val existing = manager.listWatchFaces().installedWatchFaceDetails
                    .firstOrNull { it.packageName == face.packageName }
                val details = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    if (existing == null) manager.addWatchFace(fd, token)
                    else manager.updateWatchFace(existing.slotId, fd, token)
                }
                manager.setWatchFaceAsActive(details.slotId)
                _state.value = _state.value.copy(
                    installedPackages = _state.value.installedPackages + face.packageName,
                    activePackage = face.packageName,
                    message = "${face.label} is active",
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(message = error.message ?: "Could not install ${face.label}")
            }
            _state.value = _state.value.copy(busySlug = "")
            refresh()
        }
    }

    /** Remove a face this app pushed, freeing its slot. */
    fun remove(face: WatchFacePushFace) {
        if (!WatchFacePushManagerFactory.isSupported()) return
        val context = appContext ?: return
        if (_state.value.busySlug.isNotEmpty()) return
        _state.value = _state.value.copy(busySlug = face.slug, message = "")
        scope.launch {
            runCatching {
                val manager = manager(context)
                val slot = manager.listWatchFaces().installedWatchFaceDetails
                    .firstOrNull { it.packageName == face.packageName }?.slotId
                if (slot != null) manager.removeWatchFace(slot)
                _state.value = _state.value.copy(
                    installedPackages = _state.value.installedPackages - face.packageName,
                    activePackage = if (_state.value.activePackage == face.packageName) "" else _state.value.activePackage,
                    message = "${face.label} removed",
                )
            }.onFailure { error ->
                _state.value = _state.value.copy(message = error.message ?: "Could not remove ${face.label}")
            }
            _state.value = _state.value.copy(busySlug = "")
            refresh()
        }
    }

    private fun manager(context: Context): WatchFacePushManager =
        manager ?: WatchFacePushManagerFactory.createWatchFacePushManager(context).also { manager = it }

    private fun token(context: Context, face: WatchFacePushFace): String {
        val json = context.assets.open(TOKENS_ASSET).bufferedReader().use { it.readText() }
        val tokens = JSONObject(json)
        return tokens.optString(face.apkAsset).takeIf { it.isNotEmpty() }
            ?: error("No validation token for ${face.apkAsset}; rebuild watch-faces/apks")
    }

    private fun copyAsset(context: Context, face: WatchFacePushFace): File {
        val dir = File(context.cacheDir, "watchfaces").apply { mkdirs() }
        val file = File(dir, face.apkAsset)
        context.assets.open(face.apkAsset).use { input ->
            file.outputStream().use { output -> input.copyTo(output) }
        }
        return file
    }
}
