package com.vayunmathur.photos.ui
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.vayunmathur.library.ui.DynamicTheme
import com.vayunmathur.library.util.FullscreenPage
import com.vayunmathur.library.util.MainNavigation
import com.vayunmathur.library.util.rememberNavBackStack
import com.vayunmathur.photos.data.PhotosRepository
import com.vayunmathur.photos.domain.EditorLaunchMode
import com.vayunmathur.photos.intents.validateEditIntent
import com.vayunmathur.photos.platform.VideoEditViewModel
import com.vayunmathur.photos.platform.VideoEditViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Video Edit Activity: a component activity implementation for video edit activity. */
@OptIn(UnstableApi::class)
class VideoEditActivity : ComponentActivity() {
    private val videoEditViewModel: VideoEditViewModel by viewModels {
        VideoEditViewModelFactory(application, PhotosRepository.get(application))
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
                    VideoEditNavigation(videoEditViewModel, photoId, photoUri, initialMode)
                }
            }
        }
    }
}

