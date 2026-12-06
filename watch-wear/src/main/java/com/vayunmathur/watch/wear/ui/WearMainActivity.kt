package com.vayunmathur.watch.wear.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import com.vayunmathur.watch.wear.service.ConduitService
import com.vayunmathur.watch.wear.service.WatchFacePushInstaller
import com.vayunmathur.watch.wear.service.WatchFacesBridge

/** Watch entry: starts the conduit service, then shows link status or the face list. */
class WearMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConduitService.start(this)
        WatchFacesBridge.start(this)
        WatchFacePushInstaller.start(this)
        val startOnFaces = intent.getBooleanExtra(EXTRA_SHOW_FACES, false)
        setContent {
            MaterialTheme {
                Scaffold {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
                        var route: WearRoute by remember {
                            mutableStateOf(if (startOnFaces) WearRoute.Faces else WearRoute.Status)
                        }
                        when (route) {
                            WearRoute.Status -> WatchWearStatusScreen(onOpenFaces = { route = WearRoute.Faces })
                            WearRoute.Faces -> WatchFacesScreen()
                        }
                    }
                }
            }
        }
    }

    companion object {
        /** Open the face list instead of status (picker fallback trampoline). */
        const val EXTRA_SHOW_FACES = "showFaces"
    }
}
