package com.vayunmathur.games.hub.ui.screens

import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vayunmathur.games.hub.MainRoute
import com.vayunmathur.games.hub.R
import com.vayunmathur.games.hub.network.PlayOnTvSession
import com.vayunmathur.library.ui.AppScaffold
import com.vayunmathur.library.ui.rememberPermissionRequest
import com.vayunmathur.library.util.NavBackStack

/**
 * "Play on TV": this phone as a controller for a TV-hosted game.
 *
 * The session loads its persisted sender id and device keys off the main thread
 * via [PlayOnTvSession.create], owns discovery + client + rumble, and reduces
 * them to one [ControllerPadState]; this screen binds it to [ControllerPad] and
 * closes the session cleanly on leave.
 *
 * mDNS browsing needs `ACCESS_LOCAL_NETWORK` on Android 16+, which is a
 * runtime grant — without it the NSD daemon refuses the browse and the pad
 * would spin on "looking" forever. Request it on entry; on grant, rescan so
 * a previously refused browse restarts.
 */
@Composable
fun PlayOnTvScreen(
    backStack: NavBackStack<MainRoute>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current.applicationContext
    val session by produceState<PlayOnTvSession?>(initialValue = null, context) {
        val created = PlayOnTvSession.create(context)
        value = created
        awaitDispose { created.close() }
    }
    // ACCESS_LOCAL_NETWORK is a String constant inlined at compile time, so
    // referencing it below API 37 is safe; it is only requested on API 37+,
    // where mDNS browsing actually requires the runtime grant. Below that
    // the empty placeholder is never launched (mirrors the flashcards
    // POST_NOTIFICATIONS pattern).
    val localNetworkPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            android.Manifest.permission.ACCESS_LOCAL_NETWORK
        } else {
            ""
        }
    val requestLocalNetwork =
        rememberPermissionRequest(
            localNetworkPermission,
            onResult = { granted -> if (granted) session?.rescan() },
        )
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            requestLocalNetwork()
        }
    }

    val activeSession = session
    AppScaffold(
        title = stringResource(R.string.play_on_tv),
        backStack = backStack,
        isRefreshing = activeSession == null,
        refreshEnabled = false,
    ) { padding ->
        if (activeSession == null) {
            Box(modifier.fillMaxSize().padding(padding))
        } else {
            val state by activeSession.state.collectAsStateWithLifecycle()
            ControllerPad(
                state = state,
                onConnect = activeSession::connect,
                onProveCode = activeSession::proveCode,
                onJoin = activeSession::join,
                onInput = activeSession::sendInput,
                onLeave = activeSession::leave,
                onRescan = activeSession::rescan,
                modifier = modifier.fillMaxSize().padding(padding),
            )
        }
    }
}
