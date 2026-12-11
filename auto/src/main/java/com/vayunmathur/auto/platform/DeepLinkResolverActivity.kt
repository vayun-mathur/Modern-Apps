package com.vayunmathur.auto.platform

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.vayunmathur.auto.intents.AutoEntryIntents
import com.vayunmathur.auto.intents.AutoEntryIntents.DeepLinkRoute
import com.vayunmathur.auto.service.ProjectionService
import com.vayunmathur.library.log.Log

/**
 * Deep-link resolver: routes validated chain intents (`START_USB_PROJECTION`,
 * `BT_START`, `WIRELESS_STARTUP`) into [CarStartupService] and validated
 * `maauto://` browsable links into [ProjectionService], rejecting unknown
 * actions or schemes cleanly before finishing.
 */
class DeepLinkResolverActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        when (val route = AutoEntryIntents.parseDeepLink(intent)) {
            is DeepLinkRoute.StartupChain -> {
                Log.status(TAG, "deep link ${intent?.action}; entering the startup chain")
                // CarStartupService is not a foreground service; use startService
                // so Android does not crash with ForegroundServiceDidNotStartInTimeException.
                runCatching {
                    startService(
                        Intent(this, CarStartupService::class.java)
                            .setAction(route.startupAction),
                    )
                }.onFailure { Log.status(TAG, "could not start CarStartupService", it) }
            }
            is DeepLinkRoute.OpenListener -> {
                Log.status(TAG, "deep link maauto://${route.host}; starting the listener")
                ProjectionService.start(this)
            }
            DeepLinkRoute.Rejected -> {
                Log.status(TAG, "rejecting unsupported deep link action=${intent?.action}")
            }
        }
        finish()
    }

    private companion object {
        const val TAG = "MaAuto.DeepLink"
    }
}
