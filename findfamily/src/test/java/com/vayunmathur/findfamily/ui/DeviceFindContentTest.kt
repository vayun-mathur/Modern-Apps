package com.vayunmathur.findfamily.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.vayunmathur.findfamily.domain.DeviceUwbState
import kotlin.test.Test
import org.junit.Rule
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DeviceFindContentTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun rangingShowsBigDistance() {
        rule.setContent { DeviceFindContent(DeviceUwbState.Ranging(2.5, null), onBack = {}) }
        rule.onNodeWithText("2.5 m").assertIsDisplayed()
    }

    @Test
    fun unavailableStatesHonestMessage() {
        rule.setContent { DeviceFindContent(DeviceUwbState.Unavailable, onBack = {}) }
        rule.onNodeWithText("UWB is not available", substring = true).assertIsDisplayed()
    }
}
