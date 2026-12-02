package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import com.vayunmathur.communicate.data.CommunicateLine
import kotlinx.coroutines.CoroutineScope

/**
 * Release variants of the RCS-only conversation extras: RCS does not exist
 * in release, so typing reads as inactive, typing reports are dropped, and
 * the encryption banner never renders.
 */
/** No RCS peer typing in release. */
@Composable
internal fun rememberRcsPeerTyping(
    line: CommunicateLine,
    isGroup: Boolean,
    remoteId: String?,
    address: String,
): Boolean = false

/** No RCS typing report in release. */
internal fun CoroutineScope.sendRcsTyping(
    line: CommunicateLine,
    isGroup: Boolean,
    remoteId: String?,
    address: String,
    draft: String,
) = Unit
