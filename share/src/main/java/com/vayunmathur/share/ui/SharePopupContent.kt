package com.vayunmathur.share.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.ModalBottomSheet
import com.vayunmathur.library.ui.SnackbarHost
import com.vayunmathur.library.ui.SnackbarHostState
import com.vayunmathur.library.ui.rememberModalBottomSheetState
import com.vayunmathur.library.util.AppMessages
import com.vayunmathur.share.platform.SendUiState
import com.vayunmathur.share.platform.ShareActions

@Composable
fun SharePopupContent(
    uiState: SendUiState,
    actions: ShareActions,
    permissionsDenied: Boolean,
    onDismiss: () -> Unit,
    onRequestPermissions: () -> Unit = {},
) {
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarHostState) {
        AppMessages.messages.collect { msg ->
            snackbarHostState.showSnackbar(message = msg.text)
        }
    }
    // skipPartiallyExpanded: the sheet is already sized to half the screen, so a partial state
    // would only offer a second, smaller resting place nobody asked for.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val windowHeight = LocalWindowInfo.current.containerDpSize.height
    val sheetHeight = (windowHeight / 2).coerceIn(280.dp, 560.dp).coerceAtMost(windowHeight)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(sheetHeight)
                .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            SharePopupBody(
                uiState = uiState,
                actions = actions,
                permissionsDenied = permissionsDenied,
                onRequestPermissions = onRequestPermissions,
            )
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
