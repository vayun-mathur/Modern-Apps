package com.vayunmathur.calculator

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class HardeningManifestTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun mergedManifestCarriesFleetWideHardeningAttributes() {
        var foundApplication = false
        var memtagMode: Int? = null
        var nativeHeapZeroInitialized: Boolean? = null
        var allowCrossUidActivitySwitchFromBelow: Boolean? = null
        var extractNativeLibs: Boolean? = null
        var networkSecurityConfigResId: Int? = null

        context.assets.openXmlResourceParser("AndroidManifest.xml").use { parser ->
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    when (parser.name) {
                        "application" -> {
                            foundApplication = true
                            for (i in 0 until parser.attributeCount) {
                                if (parser.getAttributeNamespace(i) != ANDROID_NS) continue
                                when (parser.getAttributeName(i)) {
                                    "memtagMode" ->
                                        memtagMode = parser.getAttributeIntValue(i, Int.MIN_VALUE)
                                    "nativeHeapZeroInitialized" ->
                                        nativeHeapZeroInitialized = parser.getAttributeBooleanValue(i, false)
                                    "allowCrossUidActivitySwitchFromBelow" ->
                                        allowCrossUidActivitySwitchFromBelow =
                                            parser.getAttributeBooleanValue(i, true)
                                    "extractNativeLibs" ->
                                        extractNativeLibs = parser.getAttributeBooleanValue(i, true)
                                    "networkSecurityConfig" ->
                                        networkSecurityConfigResId = parser.getAttributeResourceValue(i, 0)
                                }
                            }
                        }
                        "activity", "activity-alias" -> {
                            for (i in 0 until parser.attributeCount) {
                                if (parser.getAttributeNamespace(i) == ANDROID_NS &&
                                    parser.getAttributeName(i) == "allowUntrustedActivityEmbedding"
                                ) {
                                    assertFalse(
                                        parser.getAttributeBooleanValue(i, false),
                                        "Activities must not opt into untrusted activity embedding",
                                    )
                                }
                            }
                        }
                    }
                }
                event = parser.next()
            }
        }

        assertTrue(foundApplication, "Merged AndroidManifest.xml must declare <application>")
        assertEquals(
            ApplicationInfo.MEMTAG_SYNC,
            assertNotNull(memtagMode, "android:memtagMode must be present on <application>"),
        )
        assertEquals(
            true,
            assertNotNull(
                nativeHeapZeroInitialized,
                "android:nativeHeapZeroInitialized must be present on <application>",
            ),
        )
        assertEquals(
            false,
            assertNotNull(
                allowCrossUidActivitySwitchFromBelow,
                "android:allowCrossUidActivitySwitchFromBelow must be present on <application>",
            ),
        )
        assertEquals(
            false,
            assertNotNull(extractNativeLibs, "android:extractNativeLibs must be present on <application>"),
        )
        assertEquals(
            R.xml.network_security_config,
            assertNotNull(
                networkSecurityConfigResId,
                "android:networkSecurityConfig must be present on <application>",
            ),
        )
        assertEquals(
            0,
            context.applicationInfo.flags and ApplicationInfo.FLAG_EXTRACT_NATIVE_LIBS,
            "ApplicationInfo must not have FLAG_EXTRACT_NATIVE_LIBS set",
        )
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
