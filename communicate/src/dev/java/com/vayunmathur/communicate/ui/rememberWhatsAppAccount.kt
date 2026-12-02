package com.vayunmathur.communicate.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.vayunmathur.communicate.data.whatsapp.WhatsAppLineSession

/** WhatsApp account state (signed-in, number, sign-out action). */
@Composable
internal fun rememberWhatsAppAccount(): LineAccountState {
    val context = LocalContext.current
    val session = remember { WhatsAppLineSession.get(context) }
    val signedIn by session.signedInFlow.collectAsState(initial = false)
    val number by session.phoneNumberFlow.collectAsState(initial = null)
    return LineAccountState(signedIn, number) { session.signOut(context) }
}
