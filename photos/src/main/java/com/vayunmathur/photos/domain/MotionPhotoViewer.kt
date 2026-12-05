package com.vayunmathur.photos.domain

/** What one viewer page renders for a photo. */
enum class ViewerMedia {
    /** The still image (the default for every photo, motion or not). */
    STILL,

    /** The extracted motion-photo clip, only while playing. */
    MOTION_CLIP,

    /** A plain video photo. */
    VIDEO,
}

/**
 * Viewer media decision for one page. A motion photo is a still photo
 * first: it renders [ViewerMedia.STILL] until the user plays the clip
 * and extraction has produced a file, and returns to the still when
 * playback stops. (A regression here — routing a motion photo to the
 * video branch before play, or staying on it after — makes the viewer
 * show a black video surface instead of the photo.)
 */
object MotionPhotoViewer {
    fun media(hasVideoData: Boolean, motionPlaying: Boolean, hasMotionFile: Boolean): ViewerMedia =
        when {
            hasVideoData -> ViewerMedia.VIDEO
            motionPlaying && hasMotionFile -> ViewerMedia.MOTION_CLIP
            else -> ViewerMedia.STILL
        }
}
