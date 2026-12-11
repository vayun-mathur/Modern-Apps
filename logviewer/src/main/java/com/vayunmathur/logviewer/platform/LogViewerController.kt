package com.vayunmathur.logviewer.platform

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.logviewer.R
import com.vayunmathur.logviewer.domain.LogDocument
import com.vayunmathur.logviewer.domain.LogLevel
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The half of [LogViewerActions] that needs an Activity: the clipboard, the share sheet, and
 * starting the next screen.
 */
internal open class LogViewerController(
    private val activity: ComponentActivity,
    private val viewModel: LogViewerViewModel,
) : LogViewerActions {
    private var shareJob: Job? = null

    override fun copy() {
        val clip = viewModel.clipText() ?: return
        if (!copyToClipboard(viewModel.state.value.title, clip.text)) {
            AppMessages.show(activity.getString(R.string.error_unable_to_copy))
            return
        }
        AppMessages.show(
            activity.getString(
                if (clip.truncated) {
                    R.string.copied_to_clipboard_truncated
                } else {
                    R.string.copied_to_clipboard
                },
            ),
        )
    }

    override fun share() {
        if (shareJob?.isActive == true) return
        val fileName = viewModel.state.value.snapshotFileName
        shareJob =
            activity.lifecycleScope.launch {
                val uri = viewModel.shareUri()
                if (uri == null) {
                    AppMessages.show(activity.getString(R.string.error_unable_to_share))
                    return@launch
                }
                val send =
                    Intent(Intent.ACTION_SEND).apply {
                        putExtra(Intent.EXTRA_SUBJECT, fileName)
                        type = LogDocument.MIME_TYPE
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                try {
                    activity.startActivity(Intent.createChooser(send, fileName))
                } catch (e: ActivityNotFoundException) {
                    Log.error(TAG, "no activity to handle share chooser", e)
                    AppMessages.show(activity.getString(R.string.toast_unable_to_open_file))
                } catch (e: SecurityException) {
                    Log.error(TAG, "security error launching share chooser", e)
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
        } catch (e: ActivityNotFoundException) {
            Log.error(TAG, "no app to open issue tracker", e)
            // No browser (or anything else that handles https) on this build. The log is
            // already on the clipboard from copy() above, so say that instead of crashing
            // the viewer over its own Report button.
            AppMessages.show(activity.getString(R.string.error_no_app_opens_issue_tracker))
        } catch (e: SecurityException) {
            Log.error(TAG, "security error opening issue tracker", e)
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
        if (!copyToClipboard(null, stackTrace.take(MAX_STACK_TRACE_CLIP_CHARS))) {
            AppMessages.show(activity.getString(R.string.error_unable_to_copy))
            return
        }
        AppMessages.show(activity.getString(R.string.copied_to_clipboard))
    }

    protected fun start(intent: Intent) {
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.error(TAG, "unable to start activity", e)
            AppMessages.show(activity.getString(R.string.toast_unable_to_show_more_info))
        } catch (e: SecurityException) {
            Log.error(TAG, "permission denied starting activity", e)
            AppMessages.show(activity.getString(R.string.toast_unable_to_show_more_info))
        }
    }

    private fun copyToClipboard(
        label: CharSequence?,
        text: String,
    ): Boolean {
        val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return false
        return try {
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
            true
        } catch (e: SecurityException) {
            Log.error(TAG, "clipboard access denied", e)
            false
        } catch (e: IllegalStateException) {
            Log.error(TAG, "clipboard unavailable", e)
            false
        }
    }

    private companion object {
        const val TAG = "LogViewerController"
        const val ISSUES_URL = "https://github.com/vayun-mathur/Modern-Apps/issues"
        const val MAX_STACK_TRACE_CLIP_CHARS = 100_000
    }
}
