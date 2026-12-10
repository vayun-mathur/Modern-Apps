package com.vayunmathur.travel.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.vayunmathur.travel.data.BookedTrip
import com.vayunmathur.travel.domain.Pkpass
import com.vayunmathur.travel.network.OrderDetailDto
import java.io.File

/** Outcome of an "Add to Wallet" export, for messenger feedback in the binder. */
enum class WalletPassResult { OPENED, SHARED, FAILED, NOT_ELIGIBLE }

/**
 * Writes [trip]'s .pkpass to cache and opens it: first an ACTION_VIEW with the
 * pkpass MIME type (MA Wallet or any wallet app), falling back to an
 * ACTION_SEND share chooser when nothing can view it. The URI comes from this
 * app's FileProvider (see the manifest provider + `res/xml/file_paths.xml`),
 * following the repo's existing sharing pattern.
 */
fun exportWalletPass(
    context: Context,
    trip: BookedTrip,
    order: OrderDetailDto? = null,
): WalletPassResult {
    if (!Pkpass.isEligible(trip) && (order == null || !Pkpass.isEligible(order))) return WalletPassResult.NOT_ELIGIBLE
    return runCatching {
        val dir = File(context.cacheDir, "pkpass").apply { mkdirs() }
        val name =
            trip.bookingReference
                .ifBlank { trip.tripId.ifBlank { trip.orderId } }
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val file = File(dir, "$name.pkpass")
        file.writeBytes(Pkpass.buildPkpass(trip, order))
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val view =
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, Pkpass.PKPASS_MIME)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        try {
            context.startActivity(view)
            WalletPassResult.OPENED
        } catch (_: ActivityNotFoundException) {
            val send =
                Intent(Intent.ACTION_SEND).apply {
                    type = Pkpass.PKPASS_MIME
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            context.startActivity(
                Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            WalletPassResult.SHARED
        }
    }.getOrDefault(WalletPassResult.FAILED)
}
