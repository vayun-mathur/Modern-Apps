package com.vayunmathur.watch.wear.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.vayunmathur.library.log.Log
import com.vayunmathur.watch.wear.R
import com.vayunmathur.watch.wear.domain.MediaComplicationModel
import com.vayunmathur.watch.wear.domain.formatMediaComplication
import com.vayunmathur.watch.wear.ui.MediaControlsActivity

/**
 * Push-driven Wear OS watch-face complication exposing the active phone media
 * session bridged by [MediaControlsBridge]. Tapping any supported complication
 * slot opens [MediaControlsActivity].
 */
class MediaComplicationService : SuspendingComplicationDataSourceService() {
    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        val label = getString(R.string.media_complication_label)
        val previewModel =
            MediaComplicationModel(
                hasActiveSession = true,
                isPlaying = true,
                shortText = label,
                shortTitle = null,
                longText = label,
                longTitle = getString(R.string.media_controls),
                accessibilityTrackLabel = label,
            )
        return buildComplicationData(type = type, model = previewModel, tapAction = null)
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        MediaControlsBridge.start(applicationContext)
        val model =
            formatMediaComplication(
                state = MediaControlsBridge.state.value,
                notPlayingLabel = getString(R.string.media_complication_not_playing),
                idleShortLabel = getString(R.string.media_complication_label),
                fallbackTitle = getString(R.string.media_controls),
            )
        return buildComplicationData(
            type = request.complicationType,
            model = model,
            tapAction = openMediaControlsIntent(applicationContext),
        )
    }

    private fun buildComplicationData(
        type: ComplicationType,
        model: MediaComplicationModel,
        tapAction: PendingIntent?,
    ): ComplicationData? {
        val iconRes =
            if (model.isPlaying) {
                R.drawable.ic_media_ongoing_static
            } else {
                R.drawable.ic_media_complication
            }
        val icon = Icon.createWithResource(this, iconRes)
        val contentDescriptionText =
            if (model.hasActiveSession) {
                getString(R.string.media_complication_cd, model.accessibilityTrackLabel)
            } else {
                getString(R.string.media_complication_not_playing)
            }
        val contentDescription = plainText(contentDescriptionText)
        return when (type) {
            ComplicationType.LONG_TEXT -> {
                val builder =
                    LongTextComplicationData
                        .Builder(
                            text = plainText(model.longText),
                            contentDescription = contentDescription,
                        ).setMonochromaticImage(MonochromaticImage.Builder(icon).build())
                        .setTapAction(tapAction)
                model.longTitle?.let { builder.setTitle(plainText(it)) }
                builder.build()
            }
            ComplicationType.SHORT_TEXT -> {
                val builder =
                    ShortTextComplicationData
                        .Builder(
                            text = plainText(model.shortText),
                            contentDescription = contentDescription,
                        ).setMonochromaticImage(MonochromaticImage.Builder(icon).build())
                        .setTapAction(tapAction)
                model.shortTitle?.let { builder.setTitle(plainText(it)) }
                builder.build()
            }
            ComplicationType.SMALL_IMAGE ->
                SmallImageComplicationData
                    .Builder(
                        smallImage = SmallImage.Builder(icon, SmallImageType.ICON).build(),
                        contentDescription = contentDescription,
                    ).setTapAction(tapAction)
                    .build()
            ComplicationType.MONOCHROMATIC_IMAGE ->
                MonochromaticImageComplicationData
                    .Builder(
                        monochromaticImage = MonochromaticImage.Builder(icon).build(),
                        contentDescription = contentDescription,
                    ).setTapAction(tapAction)
                    .build()
            else -> null
        }
    }

    private fun plainText(value: String): PlainComplicationText = PlainComplicationText.Builder(value).build()

    companion object {
        private const val TAG = "MediaComplicationService"
        private const val TAP_REQUEST_CODE = 0x4D44

        /** Requests a watch-face complication refresh whenever active media metadata or play state changes. */
        fun requestUpdateAll(context: Context) {
            val appContext = context.applicationContext
            try {
                ComplicationDataSourceUpdateRequester
                    .create(
                        appContext,
                        ComponentName(appContext, MediaComplicationService::class.java),
                    ).requestUpdateAll()
            } catch (e: SecurityException) {
                Log.status(TAG, "Failed to request media complication update", e)
            } catch (e: IllegalStateException) {
                Log.status(TAG, "Failed to request media complication update", e)
            }
        }

        private fun openMediaControlsIntent(context: Context): PendingIntent =
            PendingIntent.getActivity(
                context,
                TAP_REQUEST_CODE,
                Intent(context, MediaControlsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}
