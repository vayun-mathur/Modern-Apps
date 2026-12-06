package com.vayunmathur.launcher.domain

/** Pure dot decision: stock shows a dot only when the user enabled
 *  `pref_icon_badging`, the listener is granted, and the package has an
 *  active notification. The 24dp stock dimen is `profile_badge_size`
 *  (work-profile briefcase), NOT the notification dot. */
object NotificationDots {
    fun shouldShow(enabled: Boolean, granted: Boolean, packageHasActive: Boolean): Boolean =
        enabled && granted && packageHasActive
}
