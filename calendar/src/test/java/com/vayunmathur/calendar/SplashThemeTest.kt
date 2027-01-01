package com.vayunmathur.calendar

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.VectorDrawable
import android.util.TypedValue
import android.view.ContextThemeWrapper
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class SplashThemeTest {

    private fun themedContext(nightMode: Int): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(base.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or nightMode
        }
        return ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_General)
    }

    private fun resolveSplashIconResId(ctx: Context): Int {
        val tv = TypedValue()
        assertTrue(ctx.theme.resolveAttribute(android.R.attr.windowSplashScreenAnimatedIcon, tv, true))
        return tv.resourceId
    }

    private fun resolveSplashBackgroundColor(ctx: Context): Int {
        val tv = TypedValue()
        assertTrue(ctx.theme.resolveAttribute(android.R.attr.windowSplashScreenBackground, tv, true))
        return if (tv.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) {
            tv.data
        } else {
            ctx.getColor(tv.resourceId)
        }
    }

    private fun resolveVectorTintColor(ctx: Context, drawableResId: Int): Int {
        ctx.resources.getXml(drawableResId).use { parser ->
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "vector") {
                    for (i in 0 until parser.attributeCount) {
                        if (parser.getAttributeName(i) == "tint") {
                            val raw = parser.getAttributeValue(i)
                            return if (raw.startsWith("#")) {
                                Color.parseColor(raw)
                            } else {
                                parser.getAttributeUnsignedIntValue(i, Color.TRANSPARENT)
                            }
                        }
                    }
                }
            }
        }
        error("No android:tint attribute found on vector drawable $drawableResId")
    }

    @Test
    @Config(qualifiers = "notnight")
    fun `light mode Theme General uses transparent black splash logo with high contrast`() {
        val ctx = themedContext(Configuration.UI_MODE_NIGHT_NO)
        val iconResId = resolveSplashIconResId(ctx)
        assertEquals(R.drawable.ic_splash_logo, iconResId)

        val drawable = ctx.getDrawable(iconResId)
        assertNotNull(drawable)
        assertIs<VectorDrawable>(drawable)
        assertFalse(drawable is AdaptiveIconDrawable)

        val tint = resolveVectorTintColor(ctx, iconResId)
        assertEquals(Color.BLACK, tint)
        assertEquals(Color.BLACK, resolveVectorTintColor(ctx, R.drawable.ic_launcher_foreground))

        val bg = resolveSplashBackgroundColor(ctx)
        val contrast = ColorUtils.calculateContrast(tint, bg)
        assertTrue(
            contrast >= 7.0,
            "Expected >= 7.0 contrast for splash logo #${Integer.toHexString(tint)} on light bg #${Integer.toHexString(bg)}, got $contrast",
        )
    }

    @Test
    @Config(qualifiers = "night")
    fun `dark mode Theme General uses transparent white splash logo with high contrast`() {
        val ctx = themedContext(Configuration.UI_MODE_NIGHT_YES)
        val iconResId = resolveSplashIconResId(ctx)
        assertEquals(R.drawable.ic_splash_logo, iconResId)

        val drawable = ctx.getDrawable(iconResId)
        assertNotNull(drawable)
        assertIs<VectorDrawable>(drawable)
        assertFalse(drawable is AdaptiveIconDrawable)

        val tint = resolveVectorTintColor(ctx, iconResId)
        assertEquals(Color.WHITE, tint)
        // Adaptive launcher icon foreground stays black over the white @color/ic_launcher_background.
        assertEquals(Color.BLACK, resolveVectorTintColor(ctx, R.drawable.ic_launcher_foreground))

        val bg = resolveSplashBackgroundColor(ctx)
        val contrast = ColorUtils.calculateContrast(tint, bg)
        assertTrue(
            contrast >= 7.0,
            "Expected >= 7.0 contrast for splash logo #${Integer.toHexString(tint)} on dark bg #${Integer.toHexString(bg)}, got $contrast",
        )
    }
}
