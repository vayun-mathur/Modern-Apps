package com.vayunmathur.wallet.platform

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.result.ActivityResultLauncher
import androidx.core.content.FileProvider
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.wallet.R
import com.vayunmathur.wallet.data.Pass
import com.vayunmathur.wallet.data.PassBuilders
import com.vayunmathur.wallet.data.PkPassFiles
import com.vayunmathur.wallet.data.WalletRepository
import com.vayunmathur.wallet.domain.AviationCatalog
import com.vayunmathur.wallet.domain.BcbpLeg
import com.vayunmathur.wallet.domain.LiveFlightResult
import com.vayunmathur.wallet.domain.formatPassShareText
import com.vayunmathur.wallet.intents.LaunchIntentContract
import com.vayunmathur.wallet.network.Networking
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** Share, duplicate, live-flight refresh, clipboard, and picker operations for [WalletViewModel]. */
internal class WalletPassOps(
    private val repository: WalletRepository,
    private val files: PkPassFiles,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /** Duplicates [pass] (including its `.pkpass` bundle when present) and returns the new row. */
    suspend fun duplicatePass(
        app: Application,
        pass: Pass,
    ): Pass {
        val copySuffix = app.getString(R.string.pass_copy_suffix)
        return withContext(ioDispatcher) {
            val now = System.currentTimeMillis()
            val probeSerial = "${pass.serialNumber.take(32)}-copy-$now"
            val copiedFile = files.duplicateFile(pass, probeSerial)
            val copy = PassBuilders.duplicate(pass, copySuffix, copiedFile, now)
            repository.upsertPass(copy)
            copy
        }
    }

    /** Runs an opt-in live flight status lookup and caches any available status in Room. */
    suspend fun refreshFlightStatus(
        app: Application,
        passId: String,
        leg: BcbpLeg,
        catalog: AviationCatalog,
    ): FlightRefreshUiState {
        val result =
            withContext(ioDispatcher) {
                Networking.fetchLiveFlightStatus(
                    context = app,
                    leg = leg,
                    origin = catalog.airport(leg.originIata),
                    destination = catalog.airport(leg.destinationIata),
                )
            }
        return when (result) {
            is LiveFlightResult.Available -> {
                withContext(ioDispatcher) { repository.updateFlightStatus(passId, result.status) }
                AppMessages.show(app.getString(R.string.flight_status_updated))
                FlightRefreshUiState()
            }
            is LiveFlightResult.Unavailable -> {
                val note = if (result.offline) FlightStatusNote.OFFLINE else FlightStatusNote.UNAVAILABLE
                FlightRefreshUiState(statusNote = note)
            }
        }
    }

    /** Shares a `.pkpass` bundle via [FileProvider], or shares a text summary for local cards/BCBP passes. */
    suspend fun sharePass(
        context: Context,
        pass: Pass,
    ) {
        if (pass.fileName.isBlank()) {
            val fields =
                repository.decodeFields(pass.primaryFieldsJson) + repository.decodeFields(pass.secondaryFieldsJson)
            val title = pass.logoText.ifBlank { pass.description }.ifBlank { pass.organizationName }
            val summary =
                formatPassShareText(title, pass.organizationName, pass.barcodeMessage, fields, pass.balance, pass.notes)
            ExternalIntents.shareText(context, summary, context.getString(R.string.pass_share))
            return
        }
        val uri =
            withContext(ioDispatcher) {
                val file = files.passFile(pass)
                if (!file.isFile) {
                    Log.status(TAG, "stored pass file missing for share: ${file.name}")
                    return@withContext null
                }
                try {
                    FileProvider.getUriForFile(context, LaunchIntentContract.FILE_PROVIDER_AUTHORITY, file)
                } catch (e: IllegalArgumentException) {
                    Log.status(TAG, "failed resolving share URI for pass", e)
                    null
                }
            }
        if (uri == null) {
            AppMessages.show(context.getString(R.string.pass_share_failed))
            return
        }
        ExternalIntents.shareFile(
            context = context,
            uri = uri,
            mimeType = "application/vnd.apple.pkpass",
            chooserTitle = context.getString(R.string.pass_share),
        )
    }

    /** Launches the system document picker for `.pkpass` files, guarding against missing handlers. */
    fun launchPassPicker(
        context: Context,
        launcher: ActivityResultLauncher<Array<String>>,
    ) {
        try {
            launcher.launch(arrayOf("application/vnd.apple.pkpass", "application/octet-stream", "*/*"))
        } catch (e: ActivityNotFoundException) {
            Log.status(TAG, "no document picker available for pass import", e)
            AppMessages.show(context.getString(R.string.pass_picker_unavailable))
        }
    }

    /** Copies [value] to the clipboard and shows a confirmation message. */
    fun copyValue(
        context: Context,
        label: String,
        value: String,
    ) {
        if (value.isBlank()) return
        ExternalIntents.copyToClipboard(context, value, label)
        AppMessages.show(context.getString(R.string.pass_copied_value, label))
    }

    private companion object {
        const val TAG = "WalletPassOps"
    }
}
