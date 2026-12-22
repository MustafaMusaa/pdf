package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.AppLanguage
import com.example.ui.i18n.stringsFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class PdfStudioUiTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app launches in Arabic RTL with Library, Tools, and Settings navigation`() {
        composeTestRule.waitForIdle()

        val ar = stringsFor(AppLanguage.ARABIC)
        assertTrue(ar.isRtl)
        assertEquals("المكتبة", ar.navLibrary)

        // Verify PDF Studio header and navigation tabs render
        composeTestRule.onNodeWithText("PDF Studio").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_library").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_tools").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_settings").assertIsDisplayed()

        // Navigate to Tools and check all 4 feature cards exist
        composeTestRule.onNodeWithTag("nav_tools").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tool_scan_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tool_images_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tool_merge_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tool_edit_card").performScrollTo().assertIsDisplayed()

        // Navigate to Settings and verify language toggle switches to English LTR
        composeTestRule.onNodeWithTag("nav_settings").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("lang_en_button").performClick()

        val en = stringsFor(AppLanguage.ENGLISH)
        assertFalse(en.isRtl)
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithText("Settings").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Language & Layout").assertIsDisplayed()
    }
}
