package com.vayunmathur.auto.platform

/**
 * One phone message notification mirrored onto the car launcher's dashboard
 * card and Notification Center.
 */
data class CarMirroredMessage(
    val id: String,
    val threadId: String,
    val sender: String,
    val body: String,
    val timestampMs: Long,
    val conversationTitle: String = sender,
    val canReply: Boolean = false,
    val canMarkRead: Boolean = false,
    val packageName: String = "",
    val appLabel: String = "",
)
