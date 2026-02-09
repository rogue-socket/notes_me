package com.example.notesme

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.and
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import org.junit.Rule
import org.junit.Test

class NotesAppTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun addNoteViaFab() {
        composeRule.onNodeWithContentDescription("Add").performClick()
        composeRule.onNodeWithText("Add note").performClick()
        composeRule.onNode(hasText("Title") and hasSetTextAction()).performTextInput("Test note")
        composeRule.onNode(hasText("Content") and hasSetTextAction()).performTextInput("Body")
        composeRule.onNodeWithText("Add").performClick()
        composeRule.onNodeWithText("Test note").assertIsDisplayed()
    }

    @Test
    fun startSelectionMode() {
        composeRule.onNodeWithContentDescription("Add").performClick()
        composeRule.onNodeWithText("Add note").performClick()
        composeRule.onNode(hasText("Title") and hasSetTextAction()).performTextInput("Pick me")
        composeRule.onNodeWithText("Add").performClick()
        composeRule.onNodeWithText("Pick me").performTouchInput { longClick() }
        composeRule.onNodeWithText("1 selected").assertIsDisplayed()
    }
}
