package com.vayunmathur.watch.wear.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import com.vayunmathur.watch.wear.platform.FacePickerOpener

/**
 * Trampoline that opens the system face picker for one face.
 *
 * Started by the watch face bridge when the phone asks for a face, or
 * with no component for the plain picker. It tries the ordered system
 * candidates for the requested component; when none resolves on this
 * build it opens the Watch app's own face list instead, whose taps
 * retry the same opener. It never targets a specific third-party
 * editor component, so a disabled provider cannot be waited on here.
 */
class FacePickerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val component = intent.getStringExtra(EXTRA_COMPONENT) ?: ""
        if (!FacePickerOpener.open(this, component)) {
            startActivity(
                Intent(this, WearMainActivity::class.java)
                    .putExtra(WearMainActivity.EXTRA_SHOW_FACES, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
        finish()
    }

    companion object {
        private const val EXTRA_COMPONENT = "component"

        /** Ask the trampoline to open the system picker for [component] (empty: plain picker). */
        fun start(context: Context, component: String) {
            context.startActivity(
                Intent(context, FacePickerActivity::class.java)
                    .putExtra(EXTRA_COMPONENT, component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }
}
