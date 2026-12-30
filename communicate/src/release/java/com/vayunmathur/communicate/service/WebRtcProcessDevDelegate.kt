package com.vayunmathur.communicate.service

import android.content.Context
import android.os.Parcel

/** Release-variant no-op delegate: WhatsApp and Signal calling live only in `:communicate-dev`. */
internal object WebRtcProcessDevDelegate {
    fun handleTransaction(context: Context, code: Int, data: Parcel, reply: Parcel): Boolean = false

    fun closeAll() = Unit
}
