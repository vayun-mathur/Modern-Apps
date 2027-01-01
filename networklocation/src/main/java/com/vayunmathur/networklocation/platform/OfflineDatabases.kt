package com.vayunmathur.networklocation.platform

import android.content.Context
import android.os.ParcelFileDescriptor
import com.vayunmathur.library.downloadservice.DownloadTls
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * The offline databases the provider reads, and where they live on disk.
 *
 * These used to ship as APK assets, but at ~3.5 GB they dominated the MAOS system image and
 * pushed the factory install zip past fastboot's 4 GiB zip limit. They are downloaded on
 * request instead, to device-protected storage so the always-on provider can reach them
 * before the user unlocks after a reboot.
 *
 * Absence is a supported state, not an error: every reader treats a zero handle as "no data",
 * so beacon lookups miss and the geocoder reports itself unavailable.
 *
 * ## Format versions
 *
 * The beacon stores carry their format version in the filename: a new format gets a new name
 * rather than a version field the readers negotiate. The geocoder keeps one name and carries its
 * version in the file header; [isPresent] reads that header, so a geocoder in an old format
 * counts as absent and the download replaces it. Either way the files are a cache of a
 * published artifact, not user data, so there is nothing to migrate — an old file is simply a
 * name nobody asks for, and [pruneStale] reclaims its multiple gigabytes.
 */
object OfflineDatabases {
    const val GEOCODER = "geocoder.db"
    const val WIFI = "wifi-v3.wpsdb"
    const val CELL = "cells-v3.wpsdb"

    /** Names shipped by earlier versions of the app, deleted on sight to reclaim space. */
    private val SUPERSEDED =
        listOf(
            "geocoder.geodb",
            "geocoder-v3.geodb",
            "wifi.wpsdb",
            "cells.wpsdb",
            "wifi-v2.wpsdb",
            "cells-v2.wpsdb",
        )

    private const val GEOCODER_URL = "https://data.maproj.org/geocoder/$GEOCODER"
    private const val WPS_BASE_URL = "https://data.maproj.org/wps/"

    /** `"MAGE"` and the format version `geocoder.rs` reads; must match `VERSION` there. */
    private const val GEOCODER_MAGIC = 0x4D414745
    private const val GEOCODER_VERSION = 5

    /**
     * Expected SHA-256 of each published database, verified by `:library:downloadservice`
     * after the transfer and refetched on mismatch.
     *
     * Presence alone is too weak a check: a store is several gigabytes fetched in resumable
     * chunks, and a truncated file is non-empty, so without a checksum it reads as installed
     * and then fails its magic check on every open, forever.
     *
     * A null hash means the download is accepted unverified. Each stays null until its database
     * has been built and published.
     */
    fun sha256For(name: String): String? =
        when (name) {
            GEOCODER -> "6032d718e3553d4790c35339adaca3bc0f3087b5db59ba6838abaa8a376647b4"
            // A device that has a store counts it as installed and never refetches it, so new
            // content for a beacon store must ship under a new filename, not just a new hash.
            WIFI -> "38ceeca09ee161a72444d5227318acdade364434e906e199a675311d0fe5f96a"
            CELL -> "831a0b961e0c37ba1b65f53bd79c70bba0fdb6698cae0cf5b6857042ab253ae7"
            else -> null
        }

    /** Download source for [name], matching the mirror the DBs are published to. */
    fun urlFor(name: String): String =
        when (name) {
            GEOCODER -> GEOCODER_URL
            else -> WPS_BASE_URL + name
        }

    /**
     * Device-protected storage, which is readable before first unlock. The provider is bound by
     * the framework and runs unattended, so it cannot wait for the user to unlock to find its
     * data. Note this only pays off once the services are also directBootAware.
     */
    fun dir(context: Context): File = context.createDeviceProtectedStorageContext().filesDir

    fun file(
        context: Context,
        name: String,
    ): File = File(dir(context), name)

    private const val TAG = "OfflineDatabases"

    /**
     * Prunes superseded databases and enqueues unmetered downloads for [models].
     * Intended to be called off the main thread. Returns false when WorkManager
     * or storage rejects the enqueue.
     */
    fun enqueueDownloads(
        context: Context,
        models: List<com.vayunmathur.library.downloadservice.ModelDownloadItem>,
        isRetry: Boolean,
    ): Boolean =
        try {
            NetworkClient.init(context.applicationContext, TrustBundle.FIRST_PARTY)
            DownloadTls.sslSocketFactoryProvider = { NetworkClient.defaultSslSocketFactory }
            // Databases in a superseded format are dead weight - several gigabytes no reader
            // will open again - so reclaim the space before pulling their replacements down.
            pruneStale(context)
            com.vayunmathur.library.downloadservice.ModelDownloadWorker.enqueueTo(
                context = context,
                models = models,
                targetDir = dir(context),
                requireUnmetered = true,
                replaceExisting = isRetry,
            )
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (e: IllegalStateException) {
            Log.error(TAG, "Failed to enqueue offline database download", e)
            false
        } catch (e: IOException) {
            Log.error(TAG, "Failed to prepare offline database download", e)
            false
        } catch (e: SecurityException) {
            Log.error(TAG, "Permission error preparing offline database download", e)
            false
        }

    fun isPresent(
        context: Context,
        name: String,
    ): Boolean {
        val f = file(context, name)
        if (!f.isFile || f.length() <= 0L) return false
        return name != GEOCODER || hasCurrentGeocoderHeader(f)
    }

    /** Header is big-endian, which is what [RandomAccessFile.readInt] reads. */
    private fun hasCurrentGeocoderHeader(f: File): Boolean =
        try {
            RandomAccessFile(f, "r").use { it.readInt() == GEOCODER_MAGIC && it.readInt() == GEOCODER_VERSION }
        } catch (e: IOException) {
            Log.status(TAG, "Geocoder header unreadable for ${f.name}", e)
            false
        }

    fun allPresent(context: Context): Boolean = listOf(GEOCODER, WIFI, CELL).all { isPresent(context, it) }

    /** Delete databases in a format no reader understands any more. Safe to call repeatedly. */
    fun pruneStale(context: Context) {
        for (name in SUPERSEDED) {
            val f = file(context, name)
            if (f.isFile && !f.delete()) {
                Log.status(TAG, "Could not delete superseded offline database $name")
            }
        }
    }

    /**
     * Open [name] for the native readers, which take an fd plus a base offset. Assets lived at
     * an offset inside the APK; a standalone file starts at 0. Returns null when the database
     * has not been downloaded yet.
     */
    fun openReadOnly(
        context: Context,
        name: String,
    ): ParcelFileDescriptor? {
        val f = file(context, name)
        if (!f.isFile || f.length() == 0L) return null
        return try {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: IOException) {
            Log.error(TAG, "Failed to open offline database $name", e)
            null
        }
    }
}
