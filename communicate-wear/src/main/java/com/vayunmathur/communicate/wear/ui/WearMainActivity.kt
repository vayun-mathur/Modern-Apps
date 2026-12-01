package com.vayunmathur.communicate.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.vayunmathur.communicate.wear.data.WearCommunicateStore
import com.vayunmathur.communicate.wear.sync.WearLinkBridge
import com.vayunmathur.library.wearlink.WearShellActivity

/**
 * Watch Communicate entry: mirrors the phone's pages (conversation list,
 * thread, call log, voicemail indicators) from the locally stored
 * snapshot/pages so it works standalone. Watch actions queue as ops the
 * phone executes; nothing here claims a phone write before its verdict.
 * An incoming-call alert overlays any route with Decline only — there is
 * no answer-on-watch because watch audio routing is not guaranteed.
 */
class WearMainActivity : WearShellActivity<WearRoute, WearCommunicateStore>(WearRoute.ConversationList) {

    override fun createStore() = WearCommunicateStore.get(this).also {
        WearLinkBridge.get(this)
        WearLinkBridge.publishWatchState(this)
    }

    @Composable
    override fun Screen(route: WearRoute, navigate: (WearRoute) -> Unit) {
        val incoming by store.incomingCall.collectAsState()
        val call = incoming
        if (call != null) {
            WearIncomingCallScreen(
                store = store,
                call = call,
                onDone = { store.setIncomingCall(null) },
            )
        } else {
            when (val current = route) {
                WearRoute.ConversationList -> WearConversationListScreen(
                    store = store,
                    onOpenThread = { navigate(WearRoute.Thread(it)) },
                    onOpenCalls = { navigate(WearRoute.CallLog) },
                    onOpenVoicemail = { navigate(WearRoute.Voicemail) },
                    onOpenPhoneOnly = { navigate(WearRoute.PhoneOnly) },
                )
                is WearRoute.Thread -> WearThreadScreen(
                    store = store,
                    threadKey = current.threadKey,
                    onReply = { navigate(WearRoute.Reply(it)) },
                    onBack = { navigate(WearRoute.ConversationList) },
                )
                is WearRoute.Reply -> WearReplyScreen(
                    store = store,
                    threadKey = current.threadKey,
                    onDone = { navigate(WearRoute.Thread(current.threadKey)) },
                )
                WearRoute.CallLog -> WearCallLogScreen(
                    store = store,
                    onBack = { navigate(WearRoute.ConversationList) },
                )
                WearRoute.Voicemail -> WearVoicemailScreen(
                    store = store,
                    onBack = { navigate(WearRoute.ConversationList) },
                )
                WearRoute.PhoneOnly -> WearPhoneOnlyScreen(
                    onBack = { navigate(WearRoute.ConversationList) },
                )
            }
        }
    }
}
