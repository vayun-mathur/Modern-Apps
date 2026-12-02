package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.vayunmathur.communicate.data.CommunicateLine

/** No RCS encryption banner in release. */
@Composable
internal fun RcsEncryptionBanner(
    line: CommunicateLine,
    remoteId: String?,
    address: String,
    refresh: Int,
    modifier: Modifier = Modifier,
) = Unit
