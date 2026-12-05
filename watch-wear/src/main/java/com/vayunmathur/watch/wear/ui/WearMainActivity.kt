package com.vayunmathur.watch.wear.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Scaffold
import com.vayunmathur.watch.wear.service.ConduitService

/** Watch entry: starts the conduit service, then shows link status. */
class WearMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConduitService.start(this)
        setContent {
            MaterialTheme {
                Scaffold {
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
                        WatchWearStatusScreen()
                    }
                }
            }
        }
    }
}
