package com.vayunmathur.music

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.vayunmathur.library.log.Log
import com.vayunmathur.library.ui.AppPermissionsGate
import com.vayunmathur.library.ui.AppPermissionsSpec
import com.vayunmathur.library.ui.MaActivity
import com.vayunmathur.library.ui.PermissionRequirement
import com.vayunmathur.library.xr.ui.SpatialAppHost
import com.vayunmathur.music.R
import com.vayunmathur.music.data.MusicRepository
import com.vayunmathur.music.platform.FormFactor
import com.vayunmathur.music.platform.MusicViewModel
import com.vayunmathur.music.platform.MusicViewModelFactory
import com.vayunmathur.music.platform.PlaybackManager
import com.vayunmathur.music.sync.WearMusicSync
import com.vayunmathur.music.ui.WearMainActivity

/**
 * Sole launcher entry of the single merged Music APK. On a watch (the
 * `android.hardware.type.watch` system feature, see [FormFactor]) it hands
 * off to [WearMainActivity] and finishes before any phone state (Room,
 * playback, phone sync, permission gate) is touched; on a phone it owns
 * the [MusicViewModel] and gates the UI on the audio permission. Playback
 * state lives in the playback service on the phone; the watch UI only
 * sends WearLink ops and reflects phone-reported state.
 */
class MainActivity : MaActivity() {

    /** True on a watch, where this activity only forwards to [WearMainActivity]. */
    private var routedToWear = false

    override fun onCreate(savedInstanceState: Bundle?) {
        routedToWear = FormFactor.isWatch(this)
        super.onCreate(savedInstanceState)
        if (routedToWear) {
            try {
                startActivity(Intent(this, WearMainActivity::class.java))
            } catch (e: ActivityNotFoundException) {
                Log.error(TAG, "WearMainActivity unavailable", e)
            }
            finish()
        }
    }

    private companion object {
        const val TAG = "MusicMainActivity"
    }

    private val musicViewModel: MusicViewModel by viewModels {
        MusicViewModelFactory(application, MusicRepository.get(application), PlaybackManager.getInstance(this))
    }

    override fun onCreateBeforeContent() {
        if (routedToWear) return
        // Phone side of the Wear OS companion: page server + playback-state
        // streamer + op executor (see sync/WearMusicSync.kt).
        WearMusicSync.start(this)
    }

    @Composable
    override fun Content() {
        // On a watch this activity is finishing towards WearMainActivity;
        // compose nothing (and touch no phone state) in the meantime.
        if (routedToWear) return
        val (permissions, message) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO) to getString(R.string.grant_audio_permissions)
        else
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE) to getString(R.string.grant_storage_permissions)
        AppPermissionsGate(
            spec = AppPermissionsSpec(
                title = message,
                requirements = listOf(PermissionRequirement.Runtime(permissions))
            )
        ) {
            // XR: spatial panel on headsets, direct render everywhere else.
            SpatialAppHost {
                Navigation(musicViewModel)
            }
        }
    }
}
