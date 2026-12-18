package com.vayunmathur.remote.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteProtocolTest {
    @Test
    fun `remote messages roundtrip through protobuf wire encoding`() {
        val messages =
            listOf(
                RemoteProtocol.Message.Configure(
                    code1 = RemoteProtocol.SUPPORTED_FEATURES,
                    deviceInfo = RemoteProtocol.DeviceInfo(model = "Pixel 9", vendor = "Google"),
                ),
                RemoteProtocol.Message.SetActive(RemoteProtocol.SUPPORTED_FEATURES),
                RemoteProtocol.Message.PingRequest(val1 = 91, val2 = 2),
                RemoteProtocol.Message.PingResponse(val1 = 91),
                RemoteProtocol.Message.KeyInject(TvKeyCode.DPAD_CENTER, RemoteProtocol.KeyDirection.SHORT),
                RemoteProtocol.Message.KeyInject(TvKeyCode.VOLUME_UP, RemoteProtocol.KeyDirection.START_LONG),
                RemoteProtocol.Message.ImeKeyInject(
                    imeCounter = 4,
                    appPackage = "com.google.android.youtube.tv",
                    textFieldStatus =
                        RemoteProtocol.TextFieldStatus(
                            counterField = 2,
                            value = "cats",
                            start = 4,
                            end = 4,
                            label = "Search",
                        ),
                ),
                RemoteProtocol.Message.ImeBatchEdit(
                    imeCounter = 4,
                    fieldCounter = 2,
                    edits = listOf(RemoteProtocol.EditInfo(insert = 1, start = 4, end = 4, value = " video")),
                ),
                RemoteProtocol.Message.ImeShowRequest(
                    RemoteProtocol.TextFieldStatus(counterField = 3, value = "", label = "Query"),
                ),
                RemoteProtocol.Message.Start(started = true),
                RemoteProtocol.Message.SetVolumeLevel(
                    playerModel = "Living Room",
                    volumeMax = 25,
                    volumeLevel = 14,
                    volumeMuted = false,
                ),
                RemoteProtocol.Message.AppLinkLaunchRequest("https://www.youtube.com"),
            )

        messages.forEach { original ->
            val decoded = RemoteProtocol.decode(RemoteProtocol.encode(original))
            assertEquals(original, decoded)
        }
    }

    @Test
    fun `ascii keycode fallback and friendly app names work`() {
        assertEquals(29, TvKeyCode.keyCodeForAscii('a'))
        assertEquals(29, TvKeyCode.keyCodeForAscii('A'))
        assertEquals(7, TvKeyCode.keyCodeForAscii('0'))
        assertEquals(TvKeyCode.SPACE, TvKeyCode.keyCodeForAscii(' '))
        assertEquals(TvKeyCode.ENTER, TvKeyCode.keyCodeForAscii('\n'))
        assertNull(TvKeyCode.keyCodeForAscii('€'))

        assertEquals("YouPipe", TvKeyCode.friendlyAppName("com.vayunmathur.youpipe"))
        assertEquals("Uniflix", TvKeyCode.friendlyAppName("com.vayunmathur.uniflix"))
        assertEquals("App Store", TvKeyCode.friendlyAppName("com.vayunmathur.appstore"))
        assertEquals("YouTube", TvKeyCode.friendlyAppName("com.google.android.youtube.tv"))
        assertEquals("Netflix", TvKeyCode.friendlyAppName("com.netflix.ninja"))
        assertEquals("Home", TvKeyCode.friendlyAppName("com.google.android.apps.tv.launcherx"))
        assertEquals("Custom", TvKeyCode.friendlyAppName("org.example.custom"))
        assertEquals("", TvKeyCode.friendlyAppName(""))
    }
}
