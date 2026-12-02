package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.communicate.data.signal.SignalLineSession

/** Signal signed-in state for the host navigation/effects. */
@Composable
internal fun rememberSignalSignedIn(): Boolean {
    val context = LocalContext.current
    val session = remember { SignalLineSession.get(context) }
    val signedIn by session.signedInFlow.collectAsState(initial = false)
    return signedIn
}
