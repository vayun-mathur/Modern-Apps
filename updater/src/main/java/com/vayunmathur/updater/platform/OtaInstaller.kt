package com.vayunmathur.updater.platform

import android.os.RecoverySystem
import android.os.UpdateEngine
import android.os.UpdateEngineCallback
import com.vayunmathur.library.log.Log
import com.vayunmathur.updater.domain.OtaPackageMetadata
import com.vayunmathur.updater.domain.OtaPackageValidation
import com.vayunmathur.updater.domain.PayloadProperties
import com.vayunmathur.updater.domain.UpdateEngineOutcome
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile
import kotlin.coroutines.resume

private const val TAG = "OtaInstaller"

private const val ENTRY_METADATA = "META-INF/com/android/metadata"
private const val ENTRY_PAYLOAD_PROPERTIES = "payload_properties.txt"
private const val ENTRY_CARE_MAP = "care_map.pb"
private const val PERCENT_SCALE = 100
private const val MAX_TEXT_ENTRY_BYTES = 1L * 1024L * 1024L
private const val MAX_CARE_MAP_BYTES = 64L * 1024L * 1024L

/**
 * Where update_engine looks for the care map, matching the reference implementation.
 *
 * The care map lists the blocks that are actually in use, letting update_engine skip verifying
 * the rest. It is an optimisation, so staging it is best-effort and never fails an install.
 */
private val CARE_MAP_PATH = File("/data/ota_package/care_map.pb")

/**
 * Turns a downloaded file into a written inactive slot.
 *
 * **The ordering in [install] is the security model and is not negotiable.**
 * `RecoverySystem.verifyPackage` runs first, against the device's `/system/etc/security/
 * otacerts.zip`, before a single byte of the package's own contents is read. Everything after
 * it — the metadata, the payload properties, the offsets — is the package describing itself,
 * and a package that has not been signature-checked can describe itself however it likes. On
 * failure the file is deleted and the install aborts; there is no bypass, no
 * "verification unavailable" fallback and no configuration that skips it. This is the only
 * thing standing between a hostile zip and a system partition.
 */
object OtaInstaller {
    /** Test seam: replaces `RecoverySystem.verifyPackage`. True means verified. Null means real. */
    internal var signatureCheckOverride: ((File, (Int) -> Unit) -> Boolean)? = null

    /** Test seam: replaces staging the care map at its on-device path. Null means the real path. */
    internal var careMapPathOverride: File? = null

    /** The payload-engine surface [install] needs, so tests can drive the completion callback. */
    internal interface PayloadEngine {
        fun bind(
            onStatusUpdate: (status: Int, percent: Float) -> Unit,
            onPayloadApplicationComplete: (errorCode: Int) -> Unit,
        ): Boolean

        fun applyPayload(
            url: String,
            offset: Long,
            headers: Array<String>,
        )

        fun cancel()

        fun unbind(): Boolean
    }

    /** Test seam: replaces constructing the real `UpdateEngine`. Null means the real engine. */
    internal var payloadEngineOverride: (() -> PayloadEngine)? = null

    private class RealPayloadEngine : PayloadEngine {
        private val engine = UpdateEngine()

        override fun bind(
            onStatusUpdate: (Int, Float) -> Unit,
            onPayloadApplicationComplete: (Int) -> Unit,
        ): Boolean =
            engine.bind(
                object : UpdateEngineCallback() {
                    override fun onStatusUpdate(
                        status: Int,
                        percent: Float,
                    ) = onStatusUpdate(status, percent)

                    override fun onPayloadApplicationComplete(errorCode: Int) = onPayloadApplicationComplete(errorCode)
                },
            )

        override fun applyPayload(
            url: String,
            offset: Long,
            headers: Array<String>,
        ) = engine.applyPayload(url, offset, 0L, headers)

        override fun cancel() = engine.cancel()

        override fun unbind(): Boolean = engine.unbind()
    }

    /** Install outcome: payload written to the inactive slot, or failure details. */
    sealed interface Result {
        /** Written to the inactive slot. A reboot will boot into it. */
        data object Applied : Result

        /** Install failed; [reason] and the retry flags guide the caller. */
        data class Failed(
            val reason: String,
            val retryable: Boolean = false,
            /** The package cannot apply to this build; see [UpdateEngineOutcome.Outcome.Failed]. */
            val initializationFailure: Boolean = false,
        ) : Result
    }

    /**
     * Verify [packageFile], check it is the package we asked for, and apply it.
     *
     * [onVerifyProgress] and [onApplyProgress] both report 0..100.
     */
    suspend fun install(
        packageFile: File,
        expected: OtaPackageValidation.Expected,
        onVerifyProgress: (percent: Int) -> Unit,
        onApplyProgress: (percent: Int) -> Unit,
    ): Result =
        withContext(Dispatchers.IO) {
            val canonicalFile =
                runCatching { packageFile.canonicalFile }
                    .onFailure { Log.error(TAG, "could not canonicalize ${packageFile.name}", it) }
                    .getOrNull()
                    ?: return@withContext Result.Failed("the package could not be read")
            if (!canonicalFile.isFile) {
                return@withContext Result.Failed("the package could not be read")
            }

            // ---- THE SECURITY BOUNDARY. Nothing below reads the package until this passes. ----
            val verification = verifySignature(canonicalFile, onVerifyProgress)
            if (verification != null) return@withContext verification

            // ---- Only now is the package trusted enough to read. ----
            val contents =
                readContents(canonicalFile)
                    ?: return@withContext abort(canonicalFile, "the package could not be read")

            val validation = OtaPackageValidation.validate(contents.metadata, expected)
            if (validation is OtaPackageValidation.Result.Rejected) {
                return@withContext abort(canonicalFile, validation.reason)
            }
            val valid = validation as OtaPackageValidation.Result.Valid

            val properties = PayloadProperties.parse(contents.payloadProperties.asSequence())
            if (properties is PayloadProperties.Result.Rejected) {
                return@withContext abort(canonicalFile, "payload properties: ${properties.reason}")
            }
            val headers = (properties as PayloadProperties.Result.Parsed).headers

            copyCareMap(canonicalFile)

            applyPayload(canonicalFile, valid.payloadOffset, headers, onApplyProgress)
        }

    /**
     * Runs the signature check. Returns null when it passed, or the failure to report.
     *
     * A failure here deletes the file. Keeping it would leave an unverified multi-gigabyte blob
     * on disk that the resume logic would happily treat as a completed download next time.
     *
     * Broad catch is deliberate: IOException, GeneralSecurityException and SecurityException
     * all mean the package is not one we signed, and an unanticipated exception type must
     * not become an accidental pass.
     */
    @Suppress("TooGenericExceptionCaught")
    private fun verifySignature(
        packageFile: File,
        onProgress: (percent: Int) -> Unit,
    ): Result.Failed? {
        signatureCheckOverride?.let { check ->
            return if (check(packageFile, onProgress)) {
                null
            } else {
                packageFile.delete()
                Result.Failed("the update package failed signature verification")
            }
        }
        return try {
            RecoverySystem.verifyPackage(
                packageFile,
                RecoverySystem.ProgressListener { progress -> onProgress(progress) },
                // null selects the device's own /system/etc/security/otacerts.zip, which holds
                // the MAOS release key. Passing our own certificate file here would be us
                // vouching for the package to ourselves.
                null,
            )
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // IOException, GeneralSecurityException and SecurityException all land here, and
            // all of them mean the same thing: this package is not one we signed. Broad on
            // purpose — an unanticipated exception type must not become an accidental pass.
            Log.error(TAG, "SIGNATURE VERIFICATION FAILED for ${packageFile.name}", e)
            packageFile.delete()
            Result.Failed("the update package failed signature verification")
        }
    }

    private fun abort(
        packageFile: File,
        reason: String,
    ): Result.Failed {
        Log.error(TAG, "rejecting ${packageFile.name}: $reason")
        packageFile.delete()
        return Result.Failed(reason)
    }

    private class Contents(
        val metadata: OtaPackageMetadata,
        val payloadProperties: List<String>,
    )

    // Broad catch is deliberate: zip reads and metadata parsing throw undocumented
    // RuntimeExceptions (not just IOException), all meaning "unreadable package".
    @Suppress("TooGenericExceptionCaught")
    private fun readContents(packageFile: File): Contents? =
        try {
            ZipFile(packageFile).use { zip ->
                val metadataEntry = zip.getEntry(ENTRY_METADATA)
                val propertiesEntry = zip.getEntry(ENTRY_PAYLOAD_PROPERTIES)
                if (metadataEntry == null || propertiesEntry == null) {
                    Log.error(TAG, "package is missing $ENTRY_METADATA or $ENTRY_PAYLOAD_PROPERTIES")
                    null
                } else if (
                    metadataEntry.size > MAX_TEXT_ENTRY_BYTES ||
                    propertiesEntry.size > MAX_TEXT_ENTRY_BYTES
                ) {
                    Log.error(TAG, "package metadata or properties entry exceeds size limit")
                    null
                } else {
                    Contents(
                        metadata =
                            zip.getInputStream(metadataEntry).bufferedReader().use { reader ->
                                OtaPackageMetadata.parse(reader.readLines().asSequence())
                            },
                        payloadProperties =
                            zip
                                .getInputStream(propertiesEntry)
                                .bufferedReader()
                                .use { it.readLines() },
                    )
                }
            }
        } catch (e: Exception) {
            Log.error(TAG, "could not read ${packageFile.name}", e)
            null
        }

    /** Owner read/write only — the direct-file equivalent of `Context.MODE_PRIVATE`. */
    private fun restrictToOwner(file: File) {
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
    }

    /**
     * Best-effort copy of the care map out of the package.
     *
     * Failure is logged and ignored: the care map only tells update_engine which blocks it can
     * skip verifying, so its absence makes the apply slower rather than wrong.
     *
     * Owner-only immediately on creation (the MODE_PRIVATE equivalent for a direct file)
     * while the package is unverified; widened to world-readable below once staged,
     * because update_engine (own uid, no DAC override) must be able to open it.
     */
    private fun copyCareMap(packageFile: File) {
        runCatching {
            ZipFile(packageFile).use { zip ->
                val entry = zip.getEntry(ENTRY_CARE_MAP)
                if (entry == null) {
                    Log.status(TAG, "$ENTRY_CARE_MAP missing; continuing without it")
                    return
                }
                if (entry.size > MAX_CARE_MAP_BYTES) {
                    Log.status(TAG, "$ENTRY_CARE_MAP exceeds size limit; continuing without it")
                    return
                }
                val dest = careMapPathOverride ?: CARE_MAP_PATH
                zip.getInputStream(entry).use { input ->
                    dest.outputStream().use { output ->
                        restrictToOwner(dest)
                        input.copyTo(output)
                    }
                }
                // update_engine reads the staged care map itself; see applyPayload.
                dest.setReadable(true, false)
            }
        }.onFailure { Log.status(TAG, "could not stage the care map; continuing without it", it) }
    }

    private data class PayloadRunResult(
        val result: Result,
        val deletePackage: Boolean,
    )

    /**
     * Hands the payload to update_engine and waits for it to finish.
     *
     * **`applyPayload` does not report failure by throwing.** It returns as soon as the work is
     * accepted, and both completion and failure arrive later on
     * `onPayloadApplicationComplete(errorCode)`. A caller that only wraps this call in a
     * try/catch sees no exception on a failed update and concludes it worked. The only thing
     * that distinguishes the two is the int, which [UpdateEngineOutcome] classifies.
     *
     * An exception from the call itself means the opposite: the request was *rejected* and
     * never started, so no completion callback will ever arrive and the continuation has to be
     * resumed here or this suspends forever.
     *
     * Broad catch is deliberate: the update_engine binder binding throws undocumented
     * RuntimeExceptions (not just SecurityException) when unavailable.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun applyPayload(
        packageFile: File,
        payloadOffset: Long,
        headers: List<String>,
        onProgress: (percent: Int) -> Unit,
    ): Result {
        val engine =
            try {
                payloadEngineOverride?.invoke() ?: RealPayloadEngine()
            } catch (e: Exception) {
                // The constructor binds to the update_engine binder and throws when it is
                // unavailable - which is what a non-privileged build looks like from here.
                Log.error(TAG, "update_engine is unavailable", e)
                return Result.Failed("the system update service is unavailable")
            }
        val runResult =
            try {
                awaitPayload(engine, packageFile, payloadOffset, headers, onProgress)
            } finally {
                // Deliberately here rather than inside the callback. The reference unbinds on the
                // calling thread after the completion arrives (Service.java:134), not from within
                // the binder callback, and unbinding from the callback thread risks deadlocking
                // against the same binder we are being called on. `finally` also covers
                // cancellation, which would otherwise leave the callback registered against a
                // service that outlives this object.
                runCatching {
                    if (!engine.unbind()) Log.status(TAG, "could not unbind update_engine")
                }.onFailure { Log.status(TAG, "could not unbind update_engine", it) }
            }
        if (runResult.deletePackage) {
            packageFile.delete()
        }
        return runResult.result
    }

    // Broad catch is deliberate: bind() crosses the binder and throws undocumented
    // RuntimeExceptions (not just SecurityException) when the service is unavailable — the
    // same condition a `false` return reports. Without it the throw escapes install(),
    // whose caller treats the result as a value, so the run would crash with no failure
    // notification and no cleanup.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun awaitPayload(
        engine: PayloadEngine,
        packageFile: File,
        payloadOffset: Long,
        headers: List<String>,
        onProgress: (percent: Int) -> Unit,
    ): PayloadRunResult =
        suspendCancellableCoroutine { continuation ->
            val resumed = AtomicBoolean(false)

            // percent is 0..1 here, not 0..100.
            val onStatusUpdate: (Int, Float) -> Unit = { _, percent ->
                onProgress((percent * PERCENT_SCALE).toInt().coerceIn(0, PERCENT_SCALE))
            }
            val onComplete: (Int) -> Unit = { errorCode ->
                continuation.finish(resumed, classifyEngineOutcome(errorCode))
            }

            // A throw reports the same unavailable-service condition as a `false` return.
            val bound =
                try {
                    engine.bind(onStatusUpdate, onComplete)
                } catch (e: Exception) {
                    Log.error(TAG, "could not bind update_engine", e)
                    false
                }
            if (!bound) {
                continuation.finish(
                    resumed,
                    PayloadRunResult(
                        Result.Failed("could not attach to the system update service"),
                        deletePackage = false,
                    ),
                )
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation {
                runCatching { engine.cancel() }
                    .onFailure { Log.status(TAG, "could not cancel update_engine", it) }
            }

            // Broad catch is deliberate: a rejected payload throws undocumented
            // RuntimeExceptions, and no completion callback follows a rejection.
            @Suppress("TooGenericExceptionCaught")
            try {
                // World-readable for the apply: update_engine runs under its own
                // uid/SELinux domain and, without DAC override, cannot open an
                // owner-only (0600) file owned by this app — the apply fails with
                // a payload transfer error. The package stays owner-only while
                // staged/downloading; only the verified file about to be applied
                // is opened up, read-only for others.
                packageFile.setReadable(true, false)
                engine.applyPayload(
                    "file://${packageFile.path}",
                    payloadOffset,
                    headers.toTypedArray(),
                )
            } catch (e: Exception) {
                // Rejected outright — most often because a payload is already applied and awaiting
                // a reboot. No completion callback follows a rejection.
                Log.error(TAG, "update_engine refused the payload", e)
                continuation.finish(
                    resumed,
                    PayloadRunResult(
                        Result.Failed("the system update service refused the update"),
                        deletePackage = false,
                    ),
                )
            }
        }

    private fun classifyEngineOutcome(errorCode: Int): PayloadRunResult =
        when (val outcome = UpdateEngineOutcome.of(errorCode)) {
            UpdateEngineOutcome.Outcome.Applied ->
                PayloadRunResult(Result.Applied, deletePackage = true)

            is UpdateEngineOutcome.Outcome.Failed -> {
                Log.error(TAG, "apply failed: ${outcome.reason} (${outcome.code})")
                PayloadRunResult(
                    Result.Failed(
                        outcome.reason,
                        outcome.retryable,
                        outcome.initializationFailure,
                    ),
                    deletePackage = true,
                )
            }
        }

    /** Completion can race cancellation or duplicate callbacks, and resuming twice throws. */
    private fun CancellableContinuation<PayloadRunResult>.finish(
        resumed: AtomicBoolean,
        result: PayloadRunResult,
    ) {
        if (resumed.compareAndSet(false, true) && isActive) resume(result)
    }
}
