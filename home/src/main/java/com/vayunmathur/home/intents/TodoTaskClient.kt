package com.vayunmathur.home.intents

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import com.vayunmathur.library.intents.todo.InsertTodoData
import com.vayunmathur.library.log.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import kotlin.coroutines.resume

private const val TAG = "TodoTaskClient"

/**
 * Cross-app client for Todo's `create_todo` servant
 * (`com.vayunmathur.todo.intents.InsertTodoIntent`), following the
 * maps/intents/RideEstimateClient.kt precedent: the two apps share only the
 * DTO in library/intents/todo and the class name, never a module.
 *
 * The servant is an [com.vayunmathur.library.util.AssistantIntent] activity
 * that finishes at once and answers over a ResultReceiver, so this launch
 * works from a background context with FLAG_ACTIVITY_NEW_TASK and no UI.
 * Returns the new task's sync id, or null when Todo is absent or silent.
 */
object TodoTaskClient {
    private const val PACKAGE = "com.vayunmathur.todo"
    private const val CLASS_NAME = "com.vayunmathur.todo.intents.InsertTodoIntent"
    private const val TIMEOUT_MS = 15_000L

    /** Whether the Todo app is installed at all. */
    fun isInstalled(context: Context): Boolean =
        runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(PACKAGE, 0)
        }.isSuccess

    /** Creates one Todo task with [title]; null on any failure (honest, never faked). */
    suspend fun createTask(
        context: Context,
        title: String,
    ): String? {
        val trimmedTitle = title.trim()
        if (trimmedTitle.isEmpty()) return null
        val appContext = context.applicationContext
        return withTimeoutOrNull(TIMEOUT_MS) {
            suspendCancellableCoroutine<String?> { cont ->
                val receiver =
                    object : ResultReceiver(Handler(Looper.getMainLooper())) {
                        override fun onReceiveResult(
                            resultCode: Int,
                            resultData: Bundle?,
                        ) {
                            if (!cont.isActive) return
                            val response = resultData?.getString("RESPONSE_DATA")
                            cont.resume(
                                if (resultCode == Activity.RESULT_OK && response != null) {
                                    runCatching {
                                        Json.decodeFromString(serializer<String>(), response)
                                    }.getOrNull()
                                } else {
                                    null
                                },
                            )
                        }
                    }
                val intent =
                    Intent().apply {
                        setClassName(PACKAGE, CLASS_NAME)
                        putExtra(
                            "DATA",
                            Json.encodeToString(serializer<InsertTodoData>(), InsertTodoData(trimmedTitle)),
                        )
                        putExtra("RECEIVER", receiver.forIpc())
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                if (intent.resolveActivity(appContext.packageManager) == null) {
                    cont.resume(null)
                    return@suspendCancellableCoroutine
                }
                try {
                    appContext.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    Log.status(TAG, "Todo activity not found", e)
                    if (cont.isActive) cont.resume(null)
                } catch (e: SecurityException) {
                    Log.status(TAG, "Todo activity launch refused", e)
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    // Strips the subclass name so Todo (which lacks this class) can unmarshal it,
    // mirroring AssistantIntent's IntentLauncher.
    private fun ResultReceiver.forIpc(): ResultReceiver {
        val parcel = Parcel.obtain()
        try {
            writeToParcel(parcel, 0)
            parcel.setDataPosition(0)
            return ResultReceiver.CREATOR.createFromParcel(parcel)
        } finally {
            parcel.recycle()
        }
    }
}
