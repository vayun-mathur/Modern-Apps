package com.vayunmathur.email.ui

import android.content.Context
import android.net.Uri
import com.vayunmathur.email.R
import com.vayunmathur.email.data.UnsubscribeMethod
import com.vayunmathur.email.intents.EmailIntentContract
import com.vayunmathur.email.platform.MessageThreadActions
import com.vayunmathur.library.ui.ExternalIntents
import com.vayunmathur.library.util.AppMessages

internal fun uriName(context: android.content.Context, uri: android.net.Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment ?: "attachment"

internal fun uriSize(context: android.content.Context, uri: android.net.Uri): Long =
    runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
        }
    }.getOrNull() ?: 0L

/** Epoch millis for [hour]:00 today (or tomorrow if that time already passed, or sameDay=false forces next day). */
internal fun scheduleTime(hour: Int, sameDay: Boolean): Long {
    val c = java.util.Calendar.getInstance()
    c.set(java.util.Calendar.HOUR_OF_DAY, hour)
    c.set(java.util.Calendar.MINUTE, 0)
    c.set(java.util.Calendar.SECOND, 0)
    c.set(java.util.Calendar.MILLISECOND, 0)
    if (!sameDay || c.timeInMillis <= System.currentTimeMillis()) {
        c.add(java.util.Calendar.DAY_OF_YEAR, 1)
    }
    return c.timeInMillis
}

/** Append an email to a comma-separated recipient field, avoiding duplicates. */
internal fun appendRecipient(field: String, email: String): String {
    val existing = field.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    if (existing.any { it.equals(email, ignoreCase = true) }) return field
    return if (existing.isEmpty()) email else existing.joinToString(", ") + ", " + email
}

/** Read the email address from a contact-picker result URI (granted per-item, no permission needed). */
internal fun contactEmail(context: android.content.Context, uri: android.net.Uri): String? =
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.ContactsContract.CommonDataKinds.Email.ADDRESS),
            null, null, null,
        )?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

/** Act on a confirmed unsubscribe option. */
internal fun performUnsubscribe(
    method: UnsubscribeMethod,
    context: android.content.Context,
    actions: MessageThreadActions,
    onCompose: (String, String) -> Unit,
) {
    when (method) {
        is UnsubscribeMethod.OneClickPost -> {
            AppMessages.show(context.getString(R.string.unsubscribing))
            actions.oneClickUnsubscribe(method.url) { ok ->
                val text = context.getString(if (ok) R.string.unsubscribed else R.string.unsubscribe_failed)
                AppMessages.show(text)
            }
        }
        is UnsubscribeMethod.OpenWeb -> {
            val failMsg = context.getString(R.string.couldn_t_open_unsubscribe_page)
            if (!EmailIntentContract.isSafeHttpUrl(method.url)) {
                AppMessages.show(failMsg)
            } else {
                ExternalIntents.openUrl(context, method.url, failMsg)
            }
        }
        is UnsubscribeMethod.SendMail -> onCompose(method.address, context.getString(R.string.unsubscribe))
    }
}
