package com.vayunmathur.wallet.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vayunmathur.library.ui.Card
import com.vayunmathur.library.ui.DetailSection
import com.vayunmathur.library.ui.MaterialTheme
import com.vayunmathur.library.ui.Text
import com.vayunmathur.wallet.R
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Displays app-private front/back photos stored under `files/identity_photos/`. */
@Composable
fun IdentityPhotoSection(
    frontPhotoFile: File?,
    backPhotoFile: File?,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    if (frontPhotoFile == null && backPhotoFile == null) return
    DetailSection(title = stringResource(R.string.id_photos_section)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (frontPhotoFile != null) {
                PrivatePhotoCard(
                    label = stringResource(R.string.id_photo_front),
                    file = frontPhotoFile,
                    ioDispatcher = ioDispatcher,
                )
            }
            if (backPhotoFile != null) {
                PrivatePhotoCard(
                    label = stringResource(R.string.id_photo_back),
                    file = backPhotoFile,
                    ioDispatcher = ioDispatcher,
                )
            }
        }
    }
}

@Composable
private fun PrivatePhotoCard(
    label: String,
    file: File,
    ioDispatcher: CoroutineDispatcher,
) {
    val bitmap: ImageBitmap? by produceState<ImageBitmap?>(initialValue = null, key1 = file.absolutePath) {
        value =
            withContext(ioDispatcher) {
                runCatching { BitmapFactory.decodeFile(file.absolutePath)?.asImageBitmap() }.getOrNull()
            }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            val loaded = bitmap
            if (loaded != null) {
                Image(
                    bitmap = loaded,
                    contentDescription = label,
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                )
            }
        }
    }
}
