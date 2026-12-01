package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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

/** No RCS encryption banner in release. */
@Composable
internal fun RcsEncryptionBanner(
    line: CommunicateLine,
    remoteId: String?,
    address: String,
    refresh: Int,
    modifier: Modifier = Modifier,
) = Unit
