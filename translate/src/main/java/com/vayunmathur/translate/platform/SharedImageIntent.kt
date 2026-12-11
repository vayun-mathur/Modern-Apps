package com.vayunmathur.translate.platform

import android.content.Intent
import android.net.Uri
import com.vayunmathur.translate.intents.LaunchIntentContract

/**
 * Pulls the image out of a Share (`ACTION_SEND`) or Open with (`ACTION_VIEW`) intent
 * aimed at the translator. Delegates validation to [LaunchIntentContract.imageUri].
 */
object SharedImageIntent {
    /** The image uri carried by [intent], or null when it carries none we accept. */
    fun imageUri(intent: Intent?): Uri? = LaunchIntentContract.imageUri(intent)
}
