package com.vayunmathur.backup.service

import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.BackupTransport
import android.app.backup.RestoreDescription
import android.app.backup.RestoreSet
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Base64
import com.vayunmathur.backup.MainActivity
import com.vayunmathur.backup.R
import com.vayunmathur.backup.data.BackupConfig
import com.vayunmathur.backup.data.backend.BackendFactory
import com.vayunmathur.backup.data.backend.BackupRepository
import com.vayunmathur.backup.domain.crypto.Crypto
import com.vayunmathur.backup.platform.crypto.KeyManager
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The system app-data backup transport: the framework's BackupManager streams each
 * app's key/value entities and full-data tar streams through here, and we encrypt them
 * with [Crypto] and store them via the active [BackupRepository] backend; restore
 * reverses it. Bound by the platform through [ConfigurableBackupTransportService].
 *
 * Live behavior requires a platform-signed priv-app install whitelisted for
 * android.permission.BACKUP; it cannot be exercised on a stock device. The framework
 * callbacks are synchronous on a binder thread, so suspend backend calls are bridged
 * through a single [runTransportBlocking] helper on [ioDispatcher].
 *
 * Ported concept (Seedvault ConfigurableBackupTransport) — see backup/LICENSE-Seedvault.
 */
class ConfigurableBackupTransport(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BackupTransport() {

    private val config = BackupConfig(context)
    private val keyManager = KeyManager(context)
    private val stateLock = Any()

    // --- Full-backup streaming state (spans performFullBackup → sendBackupData* → finishBackup) ---
    private var fullBackupPackage: String? = null
    private var fullBackupInput: InputStream? = null
    private var fullBackupTemp: File? = null
    private var fullBackupTempOut: OutputStream? = null
    private var fullBackupFailed = false

    // --- Restore state ---
    private var restorePackages: List<String> = emptyList()
    private var restoreIndex = 0
    private var currentRestorePackage: String? = null
    private var fullRestoreTemp: File? = null
    private var fullRestoreInput: InputStream? = null
    private var fullRestoreFinished = false

    // --- Identity / configuration ---

    override fun name(): String = COMPONENT
    override fun transportDirName(): String = "com.vayunmathur.backup"

    /**
     * Settings' backup page is this app's only entry point - there is no launcher icon - so
     * both intents point at [MainActivity].
     *
     * The framework distinguishes the two: [configurationIntent] is opened by tapping the
     * destination row (where a cloud transport would put account selection), while
     * [dataManagementIntent] is the "manage" affordance labelled with
     * [dataManagementIntentLabel]. This transport has a single screen covering both, so both
     * lead there rather than one of them dead-ending.
     *
     * NEW_TASK because the framework starts these from Settings' context, not an activity.
     */
    override fun configurationIntent(): Intent = settingsIntent()

    override fun dataManagementIntent(): Intent = settingsIntent()

    override fun dataManagementIntentLabel(): CharSequence =
        context.getString(R.string.data_management_label)

    private fun settingsIntent(): Intent =
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    override fun currentDestinationString(): String =
        runTransportBlocking { repoOrNull()?.backend?.displayName }
            ?: context.getString(R.string.destination_not_configured)

    override fun getTransportFlags(): Int = 0
    override fun requestBackupTime(): Long = 0
    override fun requestFullBackupTime(): Long = 0
    override fun getBackupQuota(packageName: String, isFullBackup: Boolean): Long = Long.MAX_VALUE

    override fun initializeDevice(): Int = synchronized(stateLock) {
        tryOp {
            runTransportBlocking {
                val repo = repoOrNull(forBackup = true) ?: return@runTransportBlocking TRANSPORT_NOT_INITIALIZED
                // Wipe any previous backup set so the device starts clean.
                for (pkg in repo.list(BackupRepository.KV_DIR)) repo.delete(BackupRepository.kvPackageDir(pkg))
                for (pkg in repo.list(BackupRepository.FULL_DIR)) repo.delete(BackupRepository.fullPath(pkg))
                TRANSPORT_OK
            }
        }
    }

    // --- Key/value backup ---

    override fun performBackup(packageInfo: PackageInfo, inFd: ParcelFileDescriptor): Int =
        performBackup(packageInfo, inFd, 0)

    override fun performBackup(packageInfo: PackageInfo, inFd: ParcelFileDescriptor, flags: Int): Int =
        synchronized(stateLock) {
            tryOp {
                runTransportBlocking {
                    val repo = repoOrNull(forBackup = true) ?: return@runTransportBlocking TRANSPORT_NOT_INITIALIZED
                    val pkg = requireValidPackage(packageInfo.packageName)
                    val nonIncremental = flags and FLAG_NON_INCREMENTAL != 0
                    val incremental = flags and FLAG_INCREMENTAL != 0 && !nonIncremental
                    if (incremental && repo.list(BackupRepository.kvPackageDir(pkg)).isEmpty()) {
                        return@runTransportBlocking TRANSPORT_NON_INCREMENTAL_BACKUP_REQUIRED
                    }
                    if (flags and FLAG_DATA_NOT_CHANGED != 0) return@runTransportBlocking TRANSPORT_OK
                    // Read and validate all incoming entities before mutating the backend so a
                    // truncated stream can never wipe or partially overwrite an existing backup.
                    val entities = readKvEntities(pkg, inFd)
                    applyKvEntities(repo, pkg, entities, nonIncremental)
                    TRANSPORT_OK
                }
            }
        }

    private suspend fun applyKvEntities(
        repo: BackupRepository,
        pkg: String,
        entities: List<Pair<String, ByteArray?>>,
        nonIncremental: Boolean,
    ) {
        val existingKeys = if (nonIncremental) {
            repo.list(BackupRepository.kvPackageDir(pkg)).toSet()
        } else {
            emptySet()
        }
        val writtenKeys = HashSet<String>()
        for ((keyId, data) in entities) {
            if (data == null) {
                repo.delete(BackupRepository.kvPath(pkg, keyId))
                writtenKeys.remove(keyId)
            } else {
                repo.writeEncrypted(BackupRepository.kvPath(pkg, keyId), data)
                writtenKeys.add(keyId)
            }
        }
        if (nonIncremental) {
            for (staleKey in existingKeys - writtenKeys) {
                repo.delete(BackupRepository.kvPath(pkg, staleKey))
            }
        }
        // Clear any older full-data blob so restore matches the active KV dataset.
        repo.delete(BackupRepository.fullPath(pkg))
    }

    private fun readKvEntities(pkg: String, inFd: ParcelFileDescriptor): List<Pair<String, ByteArray?>> {
        val reader = backupDataInput(inFd.fileDescriptor)
        val entities = ArrayList<Pair<String, ByteArray?>>()
        while (reader.readNextHeader()) {
            val key = reader.key
            val keyId = encodeKey(key)
            val size = reader.dataSize
            if (size < 0) {
                // A negative size marks a deleted key (incremental pass).
                entities.add(keyId to null)
            } else {
                val data = ByteArray(size)
                // readEntityData may return the entity in several chunks.
                var offset = 0
                while (offset < size) {
                    val n = reader.readEntityData(data, offset, size - offset)
                    if (n <= 0) break
                    offset += n
                }
                if (offset < size) {
                    throw IOException("truncated entity $key for $pkg: $offset of $size bytes")
                }
                entities.add(keyId to data)
            }
        }
        return entities
    }

    override fun clearBackupData(packageInfo: PackageInfo): Int = synchronized(stateLock) {
        tryOp {
            runTransportBlocking {
                val repo = repoOrNull() ?: return@runTransportBlocking TRANSPORT_NOT_INITIALIZED
                val pkg = requireValidPackage(packageInfo.packageName)
                repo.delete(BackupRepository.kvPackageDir(pkg))
                repo.delete(BackupRepository.fullPath(pkg))
                TRANSPORT_OK
            }
        }
    }

    override fun finishBackup(): Int = synchronized(stateLock) {
        tryOp {
            if (fullBackupFailed) {
                resetFullBackup()
                return@tryOp TRANSPORT_ERROR
            }
            val pkg = fullBackupPackage ?: return@tryOp TRANSPORT_OK // key/value: writes already flushed
            val temp = fullBackupTemp
            try {
                fullBackupTempOut?.flush()
                fullBackupTempOut?.close()
                fullBackupTempOut = null
                fullBackupInput?.close()
                fullBackupInput = null
                runTransportBlocking {
                    val repo = repoOrNull(forBackup = true) ?: return@runTransportBlocking TRANSPORT_NOT_INITIALIZED
                    if (temp != null && temp.exists()) {
                        FileInputStream(temp).use { repo.writeEncrypted(BackupRepository.fullPath(pkg), it) }
                        // Clear any stale KV data from before the package switched to full backup.
                        repo.delete(BackupRepository.kvPackageDir(pkg))
                    }
                    TRANSPORT_OK
                }
            } finally {
                resetFullBackup()
            }
        }
    }

    // --- Full-data backup ---

    override fun checkFullBackupSize(size: Long): Int = TRANSPORT_OK

    override fun performFullBackup(targetPackage: PackageInfo, socket: ParcelFileDescriptor): Int =
        performFullBackup(targetPackage, socket, 0)

    override fun performFullBackup(targetPackage: PackageInfo, socket: ParcelFileDescriptor, flags: Int): Int =
        synchronized(stateLock) {
            tryOp {
                if (runTransportBlocking { repoOrNull(forBackup = true) } == null) {
                    return@tryOp TRANSPORT_NOT_INITIALIZED
                }
                resetFullBackup()
                val pkg = requireValidPackage(targetPackage.packageName)
                val temp = try {
                    File.createTempFile("full-backup", ".tmp", context.cacheDir)
                } catch (e: IOException) {
                    runCatching { socket.close() }
                    throw e
                }
                fullBackupPackage = pkg
                fullBackupTemp = temp
                fullBackupInput = ParcelFileDescriptor.AutoCloseInputStream(socket)
                fullBackupTempOut = runCatching { FileOutputStream(temp) }.getOrElse { err ->
                    resetFullBackup()
                    throw err
                }
                TRANSPORT_OK
            }
        }

    override fun sendBackupData(numBytes: Int): Int = synchronized(stateLock) {
        if (numBytes < 0) {
            abortFullBackupWithError()
            return@synchronized TRANSPORT_ERROR
        }
        runCatching {
            val input = fullBackupInput ?: return@runCatching TRANSPORT_ERROR
            val out = fullBackupTempOut ?: return@runCatching TRANSPORT_ERROR
            val buffer = ByteArray(CHUNK)
            var remaining = numBytes
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read < 0) break
                out.write(buffer, 0, read)
                remaining -= read
            }
            // A short stream must not be reported as consumed: finishBackup would
            // otherwise encrypt a truncated tar as a complete full backup.
            if (remaining > 0) {
                abortFullBackupWithError()
                TRANSPORT_ERROR
            } else {
                TRANSPORT_OK
            }
        }.onFailure { e ->
            Log.error(TAG, "sendBackupData failed", e)
            abortFullBackupWithError()
        }.getOrDefault(TRANSPORT_ERROR)
    }

    override fun cancelFullBackup() {
        synchronized(stateLock) { resetFullBackup() }
    }

    // --- Restore-set discovery ---

    override fun getAvailableRestoreSets(): Array<RestoreSet> =
        arrayOf(RestoreSet(name(), Build.MODEL ?: "device", CURRENT_TOKEN))

    override fun getCurrentRestoreSet(): Long = CURRENT_TOKEN

    override fun startRestore(token: Long, packages: Array<PackageInfo>): Int = synchronized(stateLock) {
        tryOp {
            if (runTransportBlocking { repoOrNull() } == null) return@tryOp TRANSPORT_NOT_INITIALIZED
            restorePackages = packages.map { requireValidPackage(it.packageName) }
            restoreIndex = 0
            currentRestorePackage = null
            resetFullRestore()
            TRANSPORT_OK
        }
    }

    override fun nextRestorePackage(): RestoreDescription? = synchronized(stateLock) {
        runCatching {
            runTransportBlocking {
                val repo = repoOrNull() ?: return@runTransportBlocking RestoreDescription.NO_MORE_PACKAGES
                findNextRestorePackage(repo)
            }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            Log.error(TAG, "nextRestorePackage failed", e)
            currentRestorePackage = null
            resetFullRestore()
        }.getOrNull()
    }

    private suspend fun findNextRestorePackage(repo: BackupRepository): RestoreDescription {
        resetFullRestore()
        while (restoreIndex < restorePackages.size) {
            val pkg = restorePackages[restoreIndex++]
            if (repo.list(BackupRepository.kvPackageDir(pkg)).isNotEmpty()) {
                currentRestorePackage = pkg
                return RestoreDescription(pkg, RestoreDescription.TYPE_KEY_VALUE)
            }
            if (repo.exists(BackupRepository.fullPath(pkg))) {
                currentRestorePackage = pkg
                return RestoreDescription(pkg, RestoreDescription.TYPE_FULL_STREAM)
            }
        }
        currentRestorePackage = null
        return RestoreDescription.NO_MORE_PACKAGES
    }

    // --- Key/value restore ---

    override fun getRestoreData(outFd: ParcelFileDescriptor): Int = synchronized(stateLock) {
        tryOp {
            runTransportBlocking {
                val repo = repoOrNull() ?: return@runTransportBlocking TRANSPORT_NOT_INITIALIZED
                val pkg = currentRestorePackage ?: return@runTransportBlocking TRANSPORT_ERROR
                val writer = backupDataOutput(outFd.fileDescriptor)
                for (keyId in repo.list(BackupRepository.kvPackageDir(pkg)).sorted()) {
                    val data = repo.readEncrypted(BackupRepository.kvPath(pkg, keyId))
                    writer.writeEntityHeader(decodeKey(keyId), data.size)
                    if (data.isNotEmpty()) {
                        writer.writeEntityData(data, data.size)
                    }
                }
                TRANSPORT_OK
            }
        }
    }

    // --- Full-data restore ---

    override fun getNextFullRestoreDataChunk(socket: ParcelFileDescriptor): Int = synchronized(stateLock) {
        socket.use { pfd ->
            runCatching { readFullRestoreChunk(pfd) }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    Log.error(TAG, "getNextFullRestoreDataChunk failed for ${currentRestorePackage ?: "?"}", e)
                    resetFullRestore()
                }
                .getOrDefault(TRANSPORT_ERROR)
        }
    }

    private fun readFullRestoreChunk(pfd: ParcelFileDescriptor): Int {
        if (fullRestoreFinished) return NO_MORE_DATA
        val pkg = currentRestorePackage ?: return NO_MORE_DATA
        val input = openFullRestoreInput(pkg) ?: run {
            fullRestoreFinished = true
            return NO_MORE_DATA
        }
        val buffer = ByteArray(CHUNK)
        val read = input.read(buffer)
        if (read < 0) {
            resetFullRestore()
            fullRestoreFinished = true
            return NO_MORE_DATA
        }
        ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { out ->
            out.write(buffer, 0, read)
            out.flush()
        }
        return read
    }

    private fun openFullRestoreInput(pkg: String): InputStream? {
        fullRestoreInput?.let { return it }
        val temp = runTransportBlocking {
            val repo = repoOrNull() ?: throw IOException("no repo for $pkg")
            if (!repo.exists(BackupRepository.fullPath(pkg))) return@runTransportBlocking null
            val file = File.createTempFile("full-restore", ".tmp", context.cacheDir)
            fullRestoreTemp = file
            FileOutputStream(file).use { repo.readEncryptedTo(BackupRepository.fullPath(pkg), it) }
            file
        } ?: return null
        return FileInputStream(temp).also { fullRestoreInput = it }
    }

    override fun abortFullRestore(): Int = synchronized(stateLock) {
        resetFullRestore()
        fullRestoreFinished = true
        TRANSPORT_OK
    }

    override fun finishRestore() {
        synchronized(stateLock) {
            resetFullRestore()
            currentRestorePackage = null
        }
    }

    // --- Internals ---

    /**
     * Single synchronous-Binder-to-suspend bridge for [BackupTransport] overrides.
     * Framework callbacks arrive on a Binder thread, and dispatching onto [ioDispatcher]
     * keeps DataStore, keystore, and storage I/O off the caller's thread.
     */
    private fun <T> runTransportBlocking(block: suspend () -> T): T =
        runBlocking(ioDispatcher) { block() }

    private suspend fun repoOrNull(forBackup: Boolean = false): BackupRepository? =
        runCatching {
            val settings = config.settings.first()
            // The dashboard's app-data toggle gates only acquiring new backups:
            // with it off (the default) the transport must neither write nor
            // wipe app data. Restore deliberately stays available so a set
            // backed up earlier — or on another device, where the toggle is
            // still at its default — can always be brought back.
            if (forBackup && !settings.appBackupEnabled) return@runCatching null
            val backend = BackendFactory.create(context, settings) ?: return@runCatching null
            if (!keyManager.hasMasterKey()) return@runCatching null
            BackupRepository(backend, Crypto(keyManager.getMasterKey()))
        }.onFailure { e ->
            if (e is CancellationException) throw e
            // Null also means "not configured yet" (no backend / no master key
            // above); an exception here is a real setup failure worth a trail.
            Log.error(TAG, "repo unavailable: backend/key setup failed", e)
        }.getOrNull()

    private inline fun tryOp(block: () -> Int): Int =
        runCatching(block)
            .onFailure { e ->
                if (e is CancellationException) throw e
                Log.error(TAG, "backup transport operation failed", e)
            }
            .getOrDefault(TRANSPORT_ERROR)

    private fun abortFullBackupWithError() {
        resetFullBackup()
        fullBackupFailed = true
    }

    private fun resetFullBackup() {
        runCatching { fullBackupTempOut?.close() }
        runCatching { fullBackupInput?.close() }
        fullBackupTemp?.delete()
        fullBackupPackage = null
        fullBackupInput = null
        fullBackupTemp = null
        fullBackupTempOut = null
        fullBackupFailed = false
    }

    private fun resetFullRestore() {
        runCatching { fullRestoreInput?.close() }
        fullRestoreTemp?.delete()
        fullRestoreInput = null
        fullRestoreTemp = null
        fullRestoreFinished = false
    }

    private fun requireValidPackage(pkg: String?): String {
        val valid = pkg?.takeIf { it.isNotBlank() && '/' !in it && '\\' !in it }
        require(valid != null && valid != "." && valid != "..") { "invalid package name: $pkg" }
        return valid
    }

    // The FileDescriptor constructors of BackupDataInput/Output are hidden from the
    // public SDK (only the read/write methods are public API), so build them reflectively.
    private fun backupDataInput(fd: java.io.FileDescriptor): BackupDataInput =
        BackupDataInput::class.java.getDeclaredConstructor(java.io.FileDescriptor::class.java)
            .apply { isAccessible = true }.newInstance(fd)

    private fun backupDataOutput(fd: java.io.FileDescriptor): BackupDataOutput =
        BackupDataOutput::class.java.getDeclaredConstructor(java.io.FileDescriptor::class.java)
            .apply { isAccessible = true }.newInstance(fd)

    private fun encodeKey(key: String): String =
        Base64.encodeToString(key.toByteArray(Charsets.UTF_8), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun decodeKey(keyId: String): String =
        String(Base64.decode(keyId, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING), Charsets.UTF_8)

    /** Transport component name and streaming constants for [ConfigurableBackupTransport]. */
    companion object {
        private const val TAG = "BackupTransport"
        private const val COMPONENT = "com.vayunmathur.backup/.service.ConfigurableBackupTransportService"
        private const val CHUNK = 32 * 1024
        // A single current backup set; token is stable so restore can find it.
        private const val CURRENT_TOKEN = 1L
    }
}
