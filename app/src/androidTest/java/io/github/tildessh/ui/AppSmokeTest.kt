package io.github.tildessh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppSmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Before fun setUp() = resetAppData(compose.activity)

    @After fun tearDown() = resetAppData(compose.activity)

    @Test
    fun emptyHomeToHostEditorAndSettings() {
        compose.onNodeWithText("No saved hosts yet").assertIsDisplayed()

        compose.onNodeWithContentDescription("New host").performClick()
        compose.onNodeWithText("Host or IP").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()

        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("Appearance").performScrollTo().assertIsDisplayed()
    }
}
