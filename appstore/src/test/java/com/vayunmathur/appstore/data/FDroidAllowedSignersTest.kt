package com.vayunmathur.appstore.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The developer-signing gate data: index-v1's `allowedAPKSigningKeys` joined
 * against the version signer index-v2 published for the advertised build.
 */
@RunWith(RobolectricTestRunner::class)
class FDroidAllowedSignersTest {

    private val devKey = "ab".repeat(32)
    private val fdroidKey = "cd".repeat(32)

    private fun parse(json: String): FDroidAllowedSigners.Allowed =
        FDroidAllowedSigners.parse(json.byteInputStream())

    @Test
    fun `parses allowed keys and ignores apps without them`() {
        val allowed = parse(
            """
            {
              "repo": {"name": "F-Droid"},
              "apps": [
                {
                  "packageName": "com.example.devsigned",
                  "name": "Dev Signed",
                  "allowedAPKSigningKeys": ["${devKey.uppercase()}"],
                  "localized": {"en-US": {"description": "ignored"}}
                },
                {
                  "packageName": "com.example.fdroidsigned",
                  "name": "F-Droid Signed"
                }
              ],
              "packages": {"com.example.devsigned": [{"versionCode": 1}]}
            }
            """.trimIndent(),
        )

        assertEquals(1, allowed.size)
        assertEquals(setOf(devKey), allowed.keysFor("com.example.devsigned"))
        assertTrue(allowed.keysFor("com.example.fdroidsigned").isEmpty())
    }

    @Test
    fun `admits only when the advertised signer is an allowed developer key`() {
        val allowed = parse(
            """{"apps": [{"packageName": "com.example.devsigned", """ +
                """"allowedAPKSigningKeys": ["$devKey"]}]}""",
        )
        val devSigned = UnifiedApp(
            packageName = "com.example.devsigned",
            source = AppSource.FDROID,
            name = "Dev Signed",
            expectedSigners = listOf(devKey),
        )
        val wrongKey = devSigned.copy(expectedSigners = listOf(fdroidKey))
        val noSigner = devSigned.copy(expectedSigners = emptyList())
        val unlisted = UnifiedApp(
            packageName = "com.example.fdroidsigned",
            source = AppSource.FDROID,
            name = "F-Droid Signed",
            expectedSigners = listOf(fdroidKey),
        )

        assertTrue(allowed.admits(devSigned))
        // A version signer is not enough on its own: f-droid.org's per-app
        // keys look like developer keys until compared to the allowed list.
        assertFalse(allowed.admits(wrongKey))
        assertFalse(allowed.admits(noSigner))
        assertFalse(allowed.admits(unlisted))
    }

    @Test
    fun `malformed entries do not derail the rest of the apps array`() {
        val allowed = parse(
            """{"apps": ["junk", {"packageName": "com.example.devsigned", """ +
                """"allowedAPKSigningKeys": ["$devKey"]}, 42]}""",
        )

        assertEquals(setOf(devKey), allowed.keysFor("com.example.devsigned"))
    }
}
