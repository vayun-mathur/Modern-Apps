package com.vayunmathur.launcher.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDotsTest {
    @Test fun dotNeedsAllThree() {
        assertTrue(NotificationDots.shouldShow(true, true, true))
        assertFalse(NotificationDots.shouldShow(false, true, true))
        assertFalse(NotificationDots.shouldShow(true, false, true))
        assertFalse(NotificationDots.shouldShow(true, true, false))
    }
    @Test fun dotIsNotProfileBadge() {
        // 24dp is profile_badge_size (work briefcase), not the dot.
        assertTrue(Launcher3Geometry.ProfileBadgeDp == 24f)
        assertTrue(Launcher3Geometry.NotificationDotSizeDp < Launcher3Geometry.ProfileBadgeDp)
    }
}
