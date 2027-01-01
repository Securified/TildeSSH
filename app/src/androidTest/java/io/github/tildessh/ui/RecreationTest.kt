package io.github.tildessh.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.tildessh.appContainer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecreationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Before fun setUp() = resetAppData(compose.activity)

    @After fun tearDown() = resetAppData(compose.activity)

    private fun replace(label: String, value: String) {
        val field = compose.onNodeWithText(label).performScrollTo()
        field.performTextClearance()
        field.performTextInput(value)
    }

    private fun createHost(password: String = "original") {
        compose.onNodeWithContentDescription("New host").performClick()
        replace("Host or IP", "old.example")
        replace("Username", "me")
        if (password.isNotEmpty()) replace("Password (optional)", password)
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("me@old.example").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("me@old.example").assertExists()
    }

    private fun recreateProcess() {
        compose.runOnUiThread { compose.activity.viewModelStore.clear() }
        compose.activityRule.scenario.recreate()
        compose.waitForIdle()
    }

    private fun editSavedHost() {
        compose.onNodeWithContentDescription("Options for me@old.example").performClick()
        compose.onNodeWithText("Edit").performClick()
    }

    @Test fun hostEditorRestoresFieldsAndRemovalButNotTheTypedPassword() {
        createHost()
        editSavedHost()
        replace("Name (optional)", "new label")
        replace("Host or IP", "new.example")
        replace("Port", "2222")
        replace("Username", "newuser")
        replace("Group (optional)", "servers")
        replace("Password (optional)", "transient")
        compose.onNodeWithText("Remove saved password").performScrollTo().performClick()

        recreateProcess()

        compose.onNodeWithText("new label").assertExists()
        compose.onNodeWithText("new.example").assertExists()
        compose.onNodeWithText("2222").assertExists()
        compose.onNodeWithText("newuser").assertExists()
        compose.onNodeWithText("servers").assertExists()
        val password = compose.onNodeWithText("Password (optional)").fetchSemanticsNode().config
        assertEquals("", password[SemanticsProperties.EditableText].text)
        compose.onNodeWithText("The saved password will be removed when you save.").assertExists()

        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("New host").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("New host").assertExists()
        val saved = compose.activity.appContainer.hosts.items.value.single()
        assertEquals("new label", saved.name)
        assertEquals("new.example", saved.hostname)
        assertEquals(2222, saved.port)
        assertEquals("newuser", saved.username)
        assertEquals("servers", saved.group)
        assertEquals(null, saved.sealedPassword)
    }

    @Test fun emptyPasswordAfterRecreationKeepsTheSavedPassword() {
        createHost()
        val before = compose.activity.appContainer.hosts.items.value.single().sealedPassword
        editSavedHost()
        replace("Password (optional)", "transient")

        recreateProcess()
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("New host").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithContentDescription("New host").assertExists()

        assertEquals(before, compose.activity.appContainer.hosts.items.value.single().sealedPassword)
    }

    @Test fun everySettingsChoiceDialogSurvivesRecreation() {
        val settings = compose.activity.appContainer.settings
        runBlocking { settings.setAppLock(true) }
        try {
            compose.waitUntil(5_000) {
                compose.activity.appContainer.currentSettings.value?.appLock == true
            }
            compose.onNodeWithContentDescription("Settings").performClick()
            compose.waitUntil(5_000) {
                compose.onAllNodesWithText("Lock after").fetchSemanticsNodes().isNotEmpty()
            }
            val cases = listOf(
                Triple("Lock after", "Lock after", "15 minutes"),
                Triple("Disconnect idle sessions", "Disconnect idle sessions", "Never"),
                Triple("Theme", "Theme", "Light"),
            )
            for ((row, title, option) in cases) {
                compose.onNodeWithText(row).performScrollTo().performClick()
                compose.onNode(hasAnyAncestor(isDialog()) and hasText(title)).assertExists()

                compose.activityRule.scenario.recreate()
                compose.waitForIdle()

                compose.onNode(hasAnyAncestor(isDialog()) and hasText(title)).assertExists()
                compose.onNode(hasAnyAncestor(isDialog()) and hasText(option)).assertExists()
                compose.onNodeWithText("Cancel").performClick()
            }
        } finally {
            runBlocking { settings.setAppLock(false) }
        }
    }
}
