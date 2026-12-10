package com.vayunmathur.everysync.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.vayunmathur.everysync.R
import com.vayunmathur.everysync.platform.dataTypeLabelRes
import com.vayunmathur.library.ui.ConfirmDialog
import com.vayunmathur.library.ui.DateString
import com.vayunmathur.library.ui.is24Hour
import kotlin.time.Instant

/** The restore-snapshot confirmation, stateless for previews/tests. */
@Composable
fun RestoreSnapshotDialog(
    dayEpochMs: Long,
    dataType: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val day = DateString.dateTime(
        Instant.fromEpochMilliseconds(dayEpochMs),
        is24Hour(context),
    )
    val typeLabel = dataTypeLabelRes(dataType)?.let { stringResource(it) } ?: dataType
    ConfirmDialog(
        title = stringResource(R.string.snapshot_restore_title),
        message = stringResource(R.string.snapshot_restore_confirm, day, typeLabel),
        confirmLabel = stringResource(R.string.snapshot_restore),
        dismissLabel = stringResource(com.vayunmathur.library.ui.R.string.cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
