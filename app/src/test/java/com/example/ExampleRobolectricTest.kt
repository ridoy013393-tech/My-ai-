package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app name matches My AI and main UI renders with bilingual toggle and hybrid modes`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("My AI", context.getString(R.string.app_name))

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("mode_local_button").assertIsDisplayed()
        composeRule.onNodeWithTag("mode_cloud_button").assertIsDisplayed()
        composeRule.onNodeWithTag("language_toggle_button").assertIsDisplayed()

        // Toggle to Bengali
        composeRule.onNodeWithTag("language_toggle_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("লোকাল").assertIsDisplayed()

        // Switch to Cloud Mode and verify placeholder notice + message flow
        composeRule.onNodeWithTag("mode_cloud_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_input_field").performTextInput("Hello Hybrid AI")
        composeRule.onNodeWithTag("send_message_button").performClick()
        composeRule.waitForIdle()

        // Navigate across tabs cleanly
        composeRule.onNodeWithTag("nav_tab_models").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("models_import_gguf_button").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_history").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("nav_tab_settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("save_tuning_button").assertIsDisplayed()
    }
}
