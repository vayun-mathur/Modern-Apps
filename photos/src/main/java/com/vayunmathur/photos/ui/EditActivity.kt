package com.vayunmathur.photos.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.DialogPage
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.photos.data.PhotosRepository
import com.vayunmathur.photos.domain.EditorLaunchMode
import com.vayunmathur.photos.intents.validateEditIntent
import com.vayunmathur.photos.platform.PhotoEditViewModel
import com.vayunmathur.photos.platform.PhotoEditViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Edit Activity: a component activity implementation for edit activity. */
class EditActivity : ComponentActivity() {
    private val photoEditViewModel: PhotoEditViewModel by viewModels {
        PhotoEditViewModelFactory(application, PhotosRepository.get(application))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val validated = validateEditIntent(intent, packageName)
        val initialMode = validated?.mode ?: EditorLaunchMode.Advanced
        setContent {
            DynamicTheme {
                var photoId by rememberSaveable { mutableLongStateOf(validated?.photoId ?: -1L) }
                var photoUri by rememberSaveable { mutableStateOf<String?>(null) }

                LaunchedEffect(Unit) {
                    if (photoId != -1L || photoUri != null) return@LaunchedEffect
                    val targetUri = validated?.photoUri
                    if (targetUri != null) {
                        val existing = withContext(Dispatchers.IO) {
                            PhotosRepository.get(applicationContext).getByUri(targetUri)
                        }
                        if (existing.isNotEmpty()) {
                            photoId = existing.first().id
                        } else {
                            photoId = 0L
                            photoUri = targetUri
                        }
                    } else {
                        finish()
                    }
                }

                if (photoId != -1L || photoUri != null) {
                    EditNavigation(photoEditViewModel, photoId, photoUri, initialMode)
                }
            }
        }
    }
}

@Composable
fun EditNavigation(
    photoEditViewModel: PhotoEditViewModel,
    photoId: Long,
    photoUri: String?,
    initialMode: EditorLaunchMode = EditorLaunchMode.Advanced,
) {
    val startRoute: EditRoute = if (initialMode == EditorLaunchMode.Simple) {
        EditRoute.SimpleEditPhoto(photoId, photoUri)
    } else {
        EditRoute.EditPhoto(photoId, photoUri)
    }
    val backStack = rememberNavBackStack<EditRoute>(startRoute)
    MainNavigation(backStack) {
        entry<EditRoute.SimpleEditPhoto>(metadata = FullscreenPage()) {
            SimpleEditPhotoPage(backStack, photoEditViewModel, it.id, it.uri)
        }

        entry<EditRoute.EditPhoto>(metadata = FullscreenPage()) {
            EditPhotoPage(backStack, photoEditViewModel, it.id, it.uri)
        }

        entry<EditRoute.DrawingSettings>(DialogPage()) {
            DrawingSettingsPage(backStack, it.tool, it.currentColor, it.currentThickness, it.currentOpacity)
        }
    }
}
