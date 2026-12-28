package com.vayunmathur.communicate.service.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.SearchTemplate
import androidx.car.app.model.Template
import com.vayunmathur.communicate.data.SmsThread

/** Voice-keyboard reply screen: submit sends via [CommunicateCarSession.sendReply], then pops. */
internal class CommunicateCarReplyScreen(
    carContext: CarContext,
    private val session: CommunicateCarSession,
    private val thread: SmsThread,
    private val onSent: () -> Unit,
) : Screen(carContext) {
    override fun onGetTemplate(): Template =
        SearchTemplate
            .Builder(
                object : SearchTemplate.SearchCallback {
                    override fun onSearchTextChanged(searchText: String) = Unit

                    override fun onSearchSubmitted(searchText: String) {
                        if (searchText.isBlank()) return
                        session.sendReply(thread, searchText) {
                            onSent()
                            screenManager.pop()
                        }
                    }
                },
            ).setSearchHint("Reply")
            .setShowKeyboardByDefault(true)
            .build()
}
