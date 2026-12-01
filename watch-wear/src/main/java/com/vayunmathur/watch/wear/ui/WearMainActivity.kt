package com.vayunmathur.watch.wear.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.wear.compose.material.MaterialTheme
import com.vayunmathur.watch.wear.service.ConduitService

/** Watch entry: starts the conduit service, then shows link status. */
class WearMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ConduitService.start(this)
        setContent {
            MaterialTheme {
                WatchWearStatusScreen()
            }
        }
    }
}
