package com.vayunmathur.files.platform

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.vayunmathur.files.R

/**
 * "Optimize space" actions behind [FilesViewModel], as a layer of the chain
 * (see FilesCoreModel). Requesting only stages the confirmation dialog state;
 * confirming enqueues [OptimizeSpaceWorker] and clears the selection, so the
 * destructive replace never runs from a menu tap alone.
 *
 * Execution decision: an expedited WorkManager worker, not a standalone
 * foreground Service and not a plain deferrable worker. Transcoding is
 * user-initiated and can run for minutes, so it must start immediately and
 * keep running as a foreground service ([OptimizeSpaceWorker] promotes via
 * `ProgressNotificationWorker.tryStartForeground` onto WorkManager's
 * `SystemForegroundService`, `dataSync` type); WorkManager still owns
 * process-death survival and lifecycle, which a hand-rolled Service would
 * have to reimplement. Out of expedited quota it falls back to a normal
 * work request, which promotes to foreground the same way once it runs.
 */
abstract class FilesOptimizeModel(
    application: Application,
    savedStateHandle: SavedStateHandle? = null,
) : FilesShareModel(application, savedStateHandle),
    OptimizeActions {
    override fun requestOptimizeSpace() {
        if (isZipMode()) return
        val selection = selectedPathsState.value.toList()
        if (optimizeKindForSelection(selection) == null) return
        pendingOptimizeState.value = selection
    }

    override fun confirmOptimizeSpace() {
        val pending = pendingOptimizeState.value.orEmpty()
        pendingOptimizeState.value = null
        if (pending.isEmpty()) return
        val kind = optimizeKindForSelection(pending) ?: return
        val paths = pending.mapNotNull { it.realFile?.absolutePath }.toTypedArray()
        if (paths.isEmpty()) return
        val work =
            OneTimeWorkRequestBuilder<OptimizeSpaceWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(
                    workDataOf(
                        "source_paths" to paths,
                        "kind" to kind.name,
                    ),
                ).build()
        WorkManager.getInstance(getApplication<Application>()).enqueue(work)
        selectedPathsState.value = emptySet()
        emit(getApplication<Application>().getString(R.string.optimizing_started))
    }

    override fun dismissOptimizeSpace() {
        pendingOptimizeState.value = null
    }
}
