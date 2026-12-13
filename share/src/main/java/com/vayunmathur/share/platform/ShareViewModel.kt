package com.vayunmathur.share.platform

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.share.R
import com.vayunmathur.share.intents.ShareIntentContract
import com.vayunmathur.share.network.transport.Connection
import com.vayunmathur.share.platform.airdrop.AirDropSender
import com.vayunmathur.share.platform.discovery.DiscoverySource
import com.vayunmathur.share.platform.discovery.NearbyDevice
import com.vayunmathur.share.platform.receive.ShareReceiveController
import com.vayunmathur.share.platform.transfer.ShareTransferService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "ShareVM"
private const val KEY_OUTGOING_URIS = "outgoing_uris"

/**
 * ViewModel for the Share app's **send** flow.
 *
 * Everyone-mode only (no Google account, so no contact certificates):
 *  - Discovery: browse `_FC9F5ED42C8A._tcp` (resolves host/port) and scan `0xFEF3`, then merge
 *    by endpointId. Connecting needs host/port, which only the mDNS leg supplies.
 *
 * Owns no session state. The `TcpTransport` and the discovery managers come from
 * [ShareReceiveController], which outlives every Activity: one endpoint id and one
 * endpoint-info blob are shared by the BLE advertisement, the mDNS record and
 * `CONNECTION_REQUEST`, and a device that advertises one identity and dials out under another
 * is hung up on (`p000\each.java:2092-2097`).
 */
class ShareViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : AndroidViewModel(application), ShareActions {
    private val appContext: Context get() = getApplication()

    private val nsd get() = ShareReceiveController.nsd(appContext)
    private val ble get() = ShareReceiveController.ble(appContext)
    private val transport get() = ShareReceiveController.transport(appContext)
    private val airDrop get() = ShareReceiveController.airDrop(appContext)

    val localName: String get() = ShareReceiveController.localName

    fun setLocalName(name: String) = ShareReceiveController.setLocalName(appContext, name)

    // --- Send: discovery + outgoing URIs --------------------------------

    private val _hasLoaded = MutableStateFlow(false)

    /**
     * True once local outgoing-URI state hydrates and [startScan] begins, so
     * [com.vayunmathur.share.Route.Loading] resolves immediately into
     * [com.vayunmathur.share.Route.Share] while `isScanning = true` keeps the
     * scaffold refresh indicator and scanning card visible (never flashing
     * "No devices found").
     */
    val hasLoaded: StateFlow<Boolean> = _hasLoaded.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<NearbyDevice>>(emptyList())

    private val _outgoingUris = MutableStateFlow<List<Uri>>(restoreOutgoingUris(savedStateHandle))
    val outgoingUris: StateFlow<List<Uri>> = _outgoingUris.asStateFlow()

    private val _outgoingDisplayNames = MutableStateFlow<List<String>>(emptyList())

    private val _activeConnection = MutableStateFlow<Connection?>(null)

    /** Held for the whole dial-and-send, so one transfer cannot be started twice. */
    private val connecting = AtomicBoolean(false)

    private val _sendUiState = MutableStateFlow(currentSendUiState())
    val sendUiState: StateFlow<SendUiState> = _sendUiState.asStateFlow()

    private var scanNsdJob: Job? = null
    private var scanBleJob: Job? = null
    private var scanAirDropJob: Job? = null
    private var initialLoadJob: Job? = null
    private var resolveNamesJob: Job? = null

    init {
        if (_outgoingUris.value.isNotEmpty()) {
            resolveOutgoingNames(_outgoingUris.value)
        }
        viewModelScope.launch {
            combine(
                _discoveredDevices,
                _isScanning,
                _activeConnection,
                _outgoingUris,
                _outgoingDisplayNames,
            ) { devices, scanning, active, uris, names ->
                SendUiState(
                    discoveredDevices = devices,
                    isScanning = scanning,
                    outgoingUris = uris,
                    outgoingDisplayNames = names,
                    activeConnection = active,
                )
            }.collect { _sendUiState.value = it }
        }
    }

    private fun currentSendUiState(): SendUiState =
        SendUiState(
            discoveredDevices = _discoveredDevices.value,
            isScanning = _isScanning.value,
            outgoingUris = _outgoingUris.value,
            outgoingDisplayNames = _outgoingDisplayNames.value,
            activeConnection = _activeConnection.value,
        )

    override fun startScan() {
        if (_activeConnection.value != null) {
            _hasLoaded.value = true
        }
        if (!_isScanning.value) {
            _isScanning.value = true
            _discoveredDevices.value = emptyList()
            nsd.clearDiscoveredDevices()
            // Publish isScanning = true synchronously before flipping hasLoaded so
            // Route.Share's first composed frame renders the scanning state instead
            // of flashing "No devices found".
            _sendUiState.value = currentSendUiState()
            // Browse _FC9F5ED42C8A._tcp (WIFI_LAN), scan GATT 0xFEF3 (BLE), and browse _airdrop._tcp.
            scanNsdJob = launchDiscovery("NSD discover", nsd.discover())
            scanBleJob = launchDiscovery("BLE scan", ble.scan())
            scanAirDropJob = launchDiscovery("AirDrop browse", airDrop.browse())
        }
        if (!_hasLoaded.value) {
            val pendingNames = resolveNamesJob
            if (pendingNames == null || !pendingNames.isActive) {
                _hasLoaded.value = true
            } else {
                initialLoadJob?.cancel()
                initialLoadJob =
                    viewModelScope.launch {
                        try {
                            pendingNames.join()
                        } finally {
                            _hasLoaded.value = true
                        }
                    }
            }
        }
    }

    // Broad catch is deliberate: discovery flows throw undocumented RuntimeExceptions
    // (not just IOException), which read as a scan failure rather than a ViewModel crash.
    @Suppress("TooGenericExceptionCaught")
    private fun launchDiscovery(
        label: String,
        flow: Flow<NearbyDevice>,
    ): Job =
        viewModelScope.launch {
            try {
                flow.collect { dev ->
                    _discoveredDevices.value = mergeDevice(_discoveredDevices.value, dev)
                    _hasLoaded.value = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "$label error", e)
            }
        }

    private fun mergeDevice(
        current: List<NearbyDevice>,
        incoming: NearbyDevice,
    ): List<NearbyDevice> {
        val idx = current.indexOfFirst { it.endpointId == incoming.endpointId }
        return if (idx >= 0) {
            val existing = current[idx]
            // Both legs now carry the peer's advertised name, but the mDNS record is the
            // one that also supplies host/port, so prefer it and treat BLE as a tiebreak.
            val bestName =
                when {
                    incoming.source == DiscoverySource.Nsd && incoming.endpointName.isNotBlank() ->
                        incoming.endpointName
                    existing.source == DiscoverySource.Nsd && existing.endpointName.isNotBlank() ->
                        existing.endpointName
                    else -> incoming.endpointName.ifBlank { existing.endpointName }
                }
            val merged =
                existing.copy(
                    endpointName = bestName,
                    serviceId = incoming.serviceId ?: existing.serviceId,
                    host = incoming.host ?: existing.host,
                    port = incoming.port ?: existing.port,
                    source = if (incoming.source != existing.source) DiscoverySource.Both else existing.source,
                    serviceName = incoming.serviceName ?: existing.serviceName,
                    extra = incoming.extra ?: existing.extra,
                )
            current.toMutableList().also { it[idx] = merged }
        } else {
            current + incoming
        }
    }

    override fun stopScan() {
        scanNsdJob?.cancel()
        scanBleJob?.cancel()
        scanAirDropJob?.cancel()
        scanNsdJob = null
        scanBleJob = null
        scanAirDropJob = null
        nsd.stopDiscovery()
        ble.stopScan()
        _isScanning.value = false
        _sendUiState.value = currentSendUiState()
    }

    @Suppress("TooGenericExceptionCaught")
    override fun connectToDevice(device: NearbyDevice) {
        if (device.source == DiscoverySource.AirDrop) {
            sendViaAirDrop(device)
            return
        }
        val host = device.host
        val port = device.port
        if (host == null || port == null) {
            Log.status(TAG, "cannot connect to ${device.endpointName}: no host/port (needs the mDNS browse)")
            return
        }
        val uris = _outgoingUris.value
        if (uris.isEmpty()) {
            // Connecting with nothing staged streams nothing and idles until the peer's 60 s
            // accept timeout, which reads as a broken app rather than an empty selection.
            AppMessages.show(appContext.getString(R.string.share_nothing_selected))
            return
        }
        // A second tap while the first dial is still in flight would open another socket and
        // another native session, leak the first, and leave the peer with two half-sessions.
        if (!connecting.compareAndSet(false, true)) return
        // A scan competes with the transfer for the same radios, and the device is chosen.
        stopScan()
        viewModelScope.launch {
            try {
                // Retire any previous connection before opening a new one so sockets and native
                // handles do not leak when starting a second transfer without tapping Done.
                _activeConnection.value?.let { previous ->
                    _activeConnection.value = null
                    transport.disconnect(previous)
                }
                // A rename never re-advertised while hidden, so refresh the identity the
                // CONNECTION_REQUEST will carry before dialling.
                ShareReceiveController.refreshLocalIdentity(appContext)
                val conn = transport.connect(host, port)
                _activeConnection.value = conn
                ShareTransferService.startSendMode(appContext)
                if (!sendUrisOver(conn, uris)) {
                    transport.disconnect(conn)
                    if (_activeConnection.value === conn) _activeConnection.value = null
                    ShareTransferService.stop(appContext)
                    AppMessages.show(appContext.getString(R.string.share_send_failed))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "connect to ${device.endpointName} failed", e)
                AppMessages.show(appContext.getString(R.string.share_send_failed))
            } finally {
                connecting.set(false)
            }
        }
    }

    override fun setOutgoingUris(uris: List<Uri>) {
        _outgoingUris.value = uris
        savedStateHandle[KEY_OUTGOING_URIS] = ArrayList(uris.map { it.toString() })
        _sendUiState.value = currentSendUiState()
        resolveOutgoingNames(uris)
    }

    private fun resolveOutgoingNames(uris: List<Uri>) {
        resolveNamesJob?.cancel()
        resolveNamesJob = viewModelScope.launch(Dispatchers.IO) {
            val names = uris.map { resolveDisplayName(appContext, it) ?: it.toString() }
            if (_outgoingUris.value == uris) {
                _outgoingDisplayNames.value = names
                _sendUiState.value = currentSendUiState()
            }
        }
    }

    /** Entry from the share-sheet popup's intent — consumes validated [ShareIntentContract] payloads. */
    fun handleShareIntent(intent: Intent) {
        when (val payload = ShareIntentContract.parse(intent)) {
            is ShareIntentContract.Payload.Files -> setOutgoingUris(payload.uris)
            is ShareIntentContract.Payload.Text -> stageTextAsFile(payload.text)
            null -> Unit
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun stageTextAsFile(text: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val f = File(appContext.cacheDir, "share_send/shared_text.txt")
                f.parentFile?.mkdirs()
                f.writeText(text)
                val uri = Uri.fromFile(f)
                withContext(Dispatchers.Main) { setOutgoingUris(listOf(uri)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "stageTextAsFile failed", e)
                AppMessages.show(appContext.getString(R.string.share_send_failed))
            }
        }
    }

    /**
     * AirDrop has no long-lived session to show, so the outcome is reported as a message: Ask,
     * then a single Upload, then done.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun sendViaAirDrop(device: NearbyDevice) {
        val uris = _outgoingUris.value
        if (uris.isEmpty()) {
            AppMessages.show(appContext.getString(R.string.share_nothing_selected))
            return
        }
        if (!connecting.compareAndSet(false, true)) return
        stopScan()
        viewModelScope.launch {
            var files: List<File> = emptyList()
            var startedService = false
            try {
                files = withContext(Dispatchers.IO) { uris.mapNotNull { uriToTempFile(appContext, it) } }
                if (files.isEmpty()) {
                    AppMessages.show(appContext.getString(R.string.share_send_failed))
                    return@launch
                }
                ShareTransferService.startSendMode(appContext)
                startedService = true
                AppMessages.show(appContext.getString(R.string.share_airdrop_waiting, device.endpointName))
                val result = airDrop.send(device, files) { _, _ -> }
                val message =
                    when (result) {
                        AirDropSender.Result.Sent ->
                            appContext.getString(R.string.share_airdrop_sent, device.endpointName)
                        AirDropSender.Result.Declined ->
                            appContext.getString(R.string.share_airdrop_declined, device.endpointName)
                        is AirDropSender.Result.Failed ->
                            appContext.getString(R.string.share_airdrop_failed, result.reason)
                    }
                AppMessages.show(message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.status(TAG, "AirDrop send to ${device.endpointName} failed", e)
                AppMessages.show(appContext.getString(R.string.share_send_failed))
            } finally {
                if (files.isNotEmpty()) {
                    withContext(NonCancellable + Dispatchers.IO) { files.forEach { it.delete() } }
                }
                if (startedService) ShareTransferService.stop(appContext)
                connecting.set(false)
            }
        }
    }

    private suspend fun sendUrisOver(
        conn: Connection,
        uris: List<Uri>,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val files = uris.mapNotNull { uri -> uriToTempFile(appContext, uri) }
            if (files.isEmpty()) return@withContext false
            try {
                transport.sendFiles(conn, files)
                true
            } finally {
                // The staging copies exist only for the duration of the send.
                files.forEach { it.delete() }
            }
        }

    override fun clearOutgoing() {
        resolveNamesJob?.cancel()
        resolveNamesJob = null
        savedStateHandle.remove<ArrayList<String>>(KEY_OUTGOING_URIS)
        _outgoingUris.value = emptyList()
        _outgoingDisplayNames.value = emptyList()
        _sendUiState.value = currentSendUiState()
    }

    override fun disconnect(connection: Connection) {
        viewModelScope.launch {
            transport.disconnect(connection)
            if (_activeConnection.value === connection) _activeConnection.value = null
            // The send is over; the service stays up only if receiving still wants it.
            ShareTransferService.stop(appContext)
        }
    }

    override fun onCleared() {
        // Only the scan is this ViewModel's to stop: the transport, the discovery managers and
        // every live session belong to ShareReceiveController and must outlive the Activity.
        stopScan()
    }
}

private fun restoreOutgoingUris(savedStateHandle: SavedStateHandle): List<Uri> =
    savedStateHandle
        .get<List<String>>(KEY_OUTGOING_URIS)
        .orEmpty()
        .mapNotNull { raw -> runCatching { raw.toUri() }.getOrNull() }
        .filter(ShareIntentContract::isAllowedUri)

/** Share View Model Factory: creates [ShareViewModel] wired to [SavedStateHandle]. */
class ShareViewModelFactory(
    private val application: Application,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(
        modelClass: Class<T>,
        extras: CreationExtras,
    ): T {
        require(modelClass.isAssignableFrom(ShareViewModel::class.java)) {
            "Unknown ViewModel class $modelClass"
        }
        val handle = runCatching { extras.createSavedStateHandle() }.getOrElse { SavedStateHandle() }
        return ShareViewModel(application, handle) as T
    }

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(ShareViewModel::class.java)) {
            "Unknown ViewModel class $modelClass"
        }
        return ShareViewModel(application) as T
    }
}

// Broad catches are deliberate: content-resolver reads throw undocumented
// RuntimeExceptions (not just IOException/SecurityException) on bad providers.
@Suppress("TooGenericExceptionCaught")
internal fun resolveDisplayName(
    context: Context,
    uri: Uri,
): String? {
    if (uri.scheme == "file") return File(uri.path ?: "").name.takeIf { it.isNotBlank() }
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) {
        Log.dev(TAG, "resolveDisplayName failed for $uri", e)
        null
    }
}

/** Largest shared file [uriToTempFile] will stage (100 MB). */
internal const val MAX_SHARED_FILE_BYTES = 100L * 1024 * 1024

@Suppress("TooGenericExceptionCaught")
internal fun uriToTempFile(
    context: Context,
    uri: Uri,
): File? =
    try {
        val name = resolveDisplayName(context, uri) ?: "share_file_${System.currentTimeMillis()}"
        val safeName = ReceivedFileStore.sanitizeName(name, stripDirectories = false)
        val stagingDir = File(context.cacheDir, "share_send").apply { mkdirs() }
        if (uri.scheme == "file") {
            stageLocalFile(context, uri, stagingDir, safeName)
        } else {
            stageContentUri(context, uri, stagingDir, safeName)
        }
    } catch (e: Exception) {
        Log.status(TAG, "uriToTempFile failed for $uri", e)
        null
    }

private fun stageLocalFile(
    context: Context,
    uri: Uri,
    stagingDir: File,
    safeName: String,
): File? {
    val src = File(uri.path ?: "")
    if (isPrivateAppFile(context, src)) {
        Log.status(TAG, "uriToTempFile refused private app file: $uri")
        return null
    }
    if (!src.exists() || !src.isFile) return null
    val candidate = File(stagingDir, safeName)
    // Copying a file onto itself truncates it, and shared text is staged here.
    if (src.canonicalPath == candidate.canonicalPath) return src
    if (src.length() > MAX_SHARED_FILE_BYTES) {
        Log.status(TAG, "uriToTempFile skipped oversized file (> $MAX_SHARED_FILE_BYTES bytes): $uri")
        return null
    }
    // Distinct sources can share one display name (two `photo.jpg` in a
    // SEND_MULTIPLE batch): dedupe like the receive side (`ReceivedFileStore.uniqueFile`).
    val dest = ReceivedFileStore.uniqueFile(stagingDir, safeName)
    if (!ReceivedFileStore.isContainedIn(dest, stagingDir)) return null
    src.copyTo(dest, overwrite = false)
    return dest
}

private fun stageContentUri(
    context: Context,
    uri: Uri,
    stagingDir: File,
    safeName: String,
): File? {
    val dest = ReceivedFileStore.uniqueFile(stagingDir, safeName)
    if (!ReceivedFileStore.isContainedIn(dest, stagingDir)) return null
    // Size pre-check, enforced again while streaming below because a
    // provider may omit or understate its declared size.
    val declared = declaredSharedSize(context, uri)
    if (declared != null && declared > MAX_SHARED_FILE_BYTES) {
        Log.status(TAG, "uriToTempFile skipped oversized file ($declared bytes): $uri")
        return null
    }
    val copied =
        context.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { out -> copyBounded(input, out, MAX_SHARED_FILE_BYTES) }
        }
    return when {
        copied == null || copied == 0L -> {
            // No bytes arrived; leaving an empty file would consume the name.
            dest.delete()
            null
        }
        copied < 0L -> {
            // Never leave a truncated or oversized staging copy behind.
            dest.delete()
            Log.status(TAG, "uriToTempFile skipped oversized file (> $MAX_SHARED_FILE_BYTES bytes): $uri")
            null
        }
        else -> dest
    }
}

/** Copy up to [maxBytes] from [input] to [out]. Returns total bytes copied, or -1 if exceeded. */
private fun copyBounded(
    input: InputStream,
    out: OutputStream,
    maxBytes: Long,
): Long {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var copied = 0L
    var read = input.read(buffer)
    while (read >= 0) {
        copied += read
        if (copied > maxBytes) return -1L
        out.write(buffer, 0, read)
        read = input.read(buffer)
    }
    return copied
}

/** Blocks exported SEND intents from reading this app's private persistent storage directories. */
private fun isPrivateAppFile(
    context: Context,
    file: File,
): Boolean =
    runCatching {
        val target = file.canonicalPath
        val privateRoots =
            listOfNotNull(
                context.filesDir,
                context.noBackupFilesDir,
                context.codeCacheDir,
                context.getDatabasePath("probe").parentFile,
                File(context.dataDir, "shared_prefs"),
            ).map { it.canonicalPath }
        privateRoots.any { root -> target == root || target.startsWith("$root${File.separator}") }
    }.getOrDefault(false)

/** Declared size of a shared [Uri] from its provider, or null when unknown. */
@Suppress("TooGenericExceptionCaught")
private fun declaredSharedSize(
    context: Context,
    uri: Uri,
): Long? {
    if (uri.scheme != "content") return null
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            val index = c.getColumnIndex(OpenableColumns.SIZE)
            if (index != -1 && c.moveToFirst()) c.getLong(index).takeIf { it >= 0 } else null
        }
    } catch (e: Exception) {
        Log.dev(TAG, "declaredSharedSize failed for $uri", e)
        null
    }
}
