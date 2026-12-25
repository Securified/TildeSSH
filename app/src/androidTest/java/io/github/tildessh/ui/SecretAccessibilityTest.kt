package io.github.tildessh.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecretAccessibilityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Before fun setUp() = resetAppData(compose.activity)

    @After fun tearDown() = resetAppData(compose.activity)

    @Test fun pastedPrivateKeyIsMaskedToAccessibilityAndCannotBeCopiedOrCut() {
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("SSH keys").performClick()
        compose.onNodeWithContentDescription("Add key").performClick()
        compose.onNodeWithText("Paste private key").performClick()
        val secret = "FIRST\nSECOND"
        compose.onNode(hasSetTextAction()).performTextInput(secret)

        val config = compose.onNode(hasSetTextAction()).fetchSemanticsNode().config
        val accessible = config[SemanticsProperties.EditableText].text
        assertEquals("•••••\n••••••", accessible)
        assertFalse(accessible.contains("FIRST"))
        assertFalse(accessible.contains("SECOND"))
        val untransformed = config[SemanticsProperties.InputText].text
        assertEquals("•••••\n••••••", untransformed)
        assertFalse(untransformed.contains("FIRST"))
        assertFalse(untransformed.contains("SECOND"))
        assertEquals(false, config[SemanticsActions.CopyText].action?.invoke())
        assertEquals(false, config[SemanticsActions.CutText].action?.invoke())
    }
}
