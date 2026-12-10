package com.vayunmathur.pdf.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Button
import com.vayunmathur.library.ui.Text
import com.vayunmathur.pdf.R

/**
 * Stateless capture landing shown when camera permission is not granted:
 * request permission or upload an image instead. Split out of
 * [CapturePdfScreen] so screenshot captures render it from literals.
 */
@Composable
fun CaptureContent(
    onRequestPermission: () -> Unit,
    onUploadImage: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Button(onClick = onRequestPermission) {
                Text(stringResource(R.string.request_camera_permission))
            }
            Button(onClick = onUploadImage) {
                Text(stringResource(R.string.upload_image))
            }
        }
    }
}
