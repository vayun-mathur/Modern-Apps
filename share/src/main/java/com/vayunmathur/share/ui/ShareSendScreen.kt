package com.vayunmathur.share.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.vayunmathur.share.platform.ShareViewModel

@Composable
fun ShareSendScreen(
    viewModel: ShareViewModel,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.sendUiState.collectAsState()
    ShareSendContent(
        uiState = uiState,
        actions = viewModel,
        modifier = modifier,
    )
}
