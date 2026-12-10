package com.vayunmathur.logviewer.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogDocument
import com.vayunmathur.logviewer.domain.LogLevel
import kotlinx.coroutines.launch

/**
 * The half of [LogViewerActions] that needs an Activity: the clipboard, the share sheet, and
 * starting the next screen.
 */
internal open class LogViewerController(
    private val activity: ComponentActivity,
    private val viewModel: LogViewerViewModel,
) : LogViewerActions {

    override fun copy() {
        val clip = viewModel.clipText() ?: return
        copyToClipboard(viewModel.state.value.title, clip.text)
        AppMessages.show(
            activity.getString(
                if (clip.truncated) R.string.copied_to_clipboard_truncated
                else R.string.copied_to_clipboard
            )
        )
    }

    override fun share() {
        val fileName = viewModel.state.value.snapshotFileName
        activity.lifecycleScope.launch {
            val uri = viewModel.shareUri() ?: return@launch
            val send = Intent(Intent.ACTION_SEND).apply {
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                type = LogDocument.MIME_TYPE
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            try {
                activity.startActivity(Intent.createChooser(send, fileName))
            } catch (_: ActivityNotFoundException) {
                AppMessages.show(activity.getString(R.string.toast_unable_to_open_file))
            }
        }
    }

    /**
     * Copies first, then opens the tracker. Filing an issue means pasting the log into it, and a
     * browser opening over the report is the last moment the user could still have copied it.
     */
    override fun report() {
        copy()
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, ISSUES_URL.toUri()))
        } catch (_: ActivityNotFoundException) {
            // No browser (or anything else that handles https) on this build. The log is
            // already on the clipboard from copy() above, so say that instead of crashing
            // the viewer over its own Report button.
            AppMessages.show(activity.getString(R.string.error_no_app_opens_issue_tracker))
        }
    }

    override fun save(uri: Uri) = viewModel.save(uri)

    override fun zoom(factor: Float) = viewModel.zoom(factor)

    /** The filter and extra actions do nothing by default; each entry point overrides what it offers. */
    override fun setBuffers(buffers: List<String>) = Unit

    override fun setLevel(level: LogLevel) = Unit

    override fun setFilter(regex: String) = Unit

    override fun perform(action: ExtraAction) = Unit

    override fun dismissStackTrace() = viewModel.dismissStackTrace()

    override fun copyStackTrace() {
        val stackTrace = viewModel.state.value.stackTrace ?: return
        copyToClipboard(null, stackTrace)
        AppMessages.show(activity.getString(R.string.copied_to_clipboard))
    }

    protected fun start(intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            AppMessages.show(activity.getString(R.string.toast_unable_to_show_more_info))
        } catch (_: SecurityException) {
            AppMessages.show(activity.getString(R.string.toast_unable_to_show_more_info))
        }
    }


    private fun copyToClipboard(label: CharSequence?, text: String) {
        activity.getSystemService(ClipboardManager::class.java)
            ?.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private companion object {
        const val ISSUES_URL = "https://github.com/vayun-mathur/Modern-Apps/issues"
    }
}

