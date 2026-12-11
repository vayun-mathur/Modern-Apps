package com.vayunmathur.travel.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.domain.Pkpass
import com.vayunmathur.travel.network.OrderDetailDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val WALLET_PASS_TAG = "Travel.WalletPass"

/** Outcome of an "Add to Wallet" export, for messenger feedback in the binder. */
enum class WalletPassResult { OPENED, SHARED, FAILED, NOT_ELIGIBLE }

/**
 * Writes [trip]'s .pkpass to cache on [Dispatchers.IO] and opens it on
 * [Dispatchers.Main]: first an ACTION_VIEW with the pkpass MIME type (MA Wallet
 * or any wallet app), falling back to an ACTION_SEND share chooser via
 * [ExternalIntents.shareFile] when nothing can view it. The URI comes from this
 * app's FileProvider (see the manifest provider + `res/xml/file_paths.xml`).
 */
suspend fun exportWalletPass(
    context: Context,
    trip: BookedTrip,
    order: OrderDetailDto? = null,
): WalletPassResult {
    if (!Pkpass.isEligible(trip) && (order == null || !Pkpass.isEligible(order))) {
        return WalletPassResult.NOT_ELIGIBLE
    }
    val uri =
        runCatching {
            withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "pkpass").apply { mkdirs() }
                val name =
                    trip.bookingReference
                        .ifBlank { trip.tripId.ifBlank { trip.orderId } }
                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                val file = File(dir, "$name.pkpass")
                file.writeBytes(Pkpass.buildPkpass(trip, order))
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            Log.error(WALLET_PASS_TAG, "Failed to write wallet pass file", error)
            return WalletPassResult.FAILED
        }

    return withContext(Dispatchers.Main.immediate) {
        val view =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, Pkpass.PKPASS_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        val opened =
            runCatching {
                context.startActivity(view)
                true
            }.getOrElse { error ->
                if (error is CancellationException) throw error
                if (error !is ActivityNotFoundException) {
                    Log.error(WALLET_PASS_TAG, "Failed to view wallet pass", error)
                    return@withContext WalletPassResult.FAILED
                }
                false
            }
        if (opened) {
            WalletPassResult.OPENED
        } else if (ExternalIntents.shareFile(context, uri, Pkpass.PKPASS_MIME)) {
            WalletPassResult.SHARED
        } else {
            Log.status(WALLET_PASS_TAG, "No activity available to view or share wallet pass")
            WalletPassResult.FAILED
        }
    }
}
