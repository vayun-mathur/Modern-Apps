package com.vayunmathur.office

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.vayunmathur.library.network.NetworkClient
import com.vayunmathur.library.network.TrustBundle
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.office.intents.OfficeIntents
import com.vayunmathur.office.platform.OfficeViewModel
import com.vayunmathur.office.platform.requestToJoin
import com.vayunmathur.office.ui.OfficeAppTheme

/** Entry activity hosting Office home, join-link handling and document editing. */
class MainActivity : MaActivity() {
    private val viewModel: OfficeViewModel by viewModels()
    private var intentDocumentUri by mutableStateOf<Uri?>(null)
    private var intentDocumentSeq by mutableIntStateOf(0)

    override fun onCreateBeforeContent() {
        // FIRST_PARTY: api.maproj.org + data.maproj.org -> ISRG+GTS
        NetworkClient.init(this, TrustBundle.FIRST_PARTY)
        viewModel.loadSettings(this)

        when (val incoming = OfficeIntents.parse(this, intent)) {
            is OfficeIntents.Incoming.JoinLink -> {
                handleJoinLink(incoming)
                intentDocumentUri = null
            }
            is OfficeIntents.Incoming.OpenDocument -> {
                intentDocumentUri = incoming.uri
            }
            OfficeIntents.Incoming.None -> {
                intentDocumentUri = null
            }
        }
    }

    @Composable
    override fun AppTheme(content: @Composable () -> Unit) {
        OfficeAppTheme(content = content)
    }

    @Composable
    override fun Content() {
        // XR: spatial panel on headsets, direct render everywhere else.
        SpatialAppHost {
            Navigation(viewModel, this, intentDocumentUri, intentDocumentSeq)
        }
    }

    /**
     * Resolves a human-readable file name (with extension) for an opened uri. Content
     * uris from other apps often expose an opaque document id as their last path
     * segment with no extension; DocumentImporter routes by extension, so query
     * OpenableColumns.DISPLAY_NAME first to keep extension-based routing working for
     * files opened via intents (falling back to the last path segment).
     */
    internal fun resolveDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "content") {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { return it }
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "document"
    }

    /** MIME types accepted by the document picker. */
    internal val odfMimeTypes = arrayOf(
        "application/vnd.oasis.opendocument.text",
        "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
        "application/vnd.oasis.opendocument.graphics",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "text/csv",
        "text/comma-separated-values",
        "text/tab-separated-values",
        "text/markdown",
        "text/plain",
        "text/xml",
        "application/xml",
    )

    /**
     * Holds on to the picker's grant so Save can still write back to the chosen document after the
     * transient grant expires. Falls back to a read-only grant for providers that refuse write.
     */
    internal fun persistUriGrant(uri: Uri) {
        val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (runCatching { contentResolver.takePersistableUriPermission(uri, readWrite) }.isFailure) {
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // singleTop: warm-start join links and viewed/shared document intents arrive here.
        setIntent(intent)
        when (val incoming = OfficeIntents.parse(this, intent)) {
            is OfficeIntents.Incoming.JoinLink -> handleJoinLink(incoming)
            is OfficeIntents.Incoming.OpenDocument -> {
                intentDocumentUri = incoming.uri
                intentDocumentSeq++
            }
            OfficeIntents.Incoming.None -> Unit
        }
    }

    /** Fires a sealed join request to the owner and confirms via [AppMessages]. */
    private fun handleJoinLink(link: OfficeIntents.Incoming.JoinLink) {
        AppMessages.show(getString(R.string.join_request_sending))
        viewModel.requestToJoin(link.docId, link.ownerId) { ok ->
            AppMessages.show(
                getString(if (ok) R.string.join_request_sent else R.string.join_request_failed),
                duration = AppMessages.Duration.Long,
            )
        }
    }
}
