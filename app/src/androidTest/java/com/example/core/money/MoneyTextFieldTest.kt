package com.example.core.money

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MoneyTextFieldTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun moneyTextFieldParsesExactMathematicalRulesAndIntermediateStates() {
        var latestValue: Long? = 0L

        composeTestRule.setContent {
            MoneyTextField(
                value = latestValue,
                onValueChange = { latestValue = it },
                label = "Tutar"
            )
        }

        // 17099 → 1.709.900 kuruş
        composeTestRule.onNodeWithText("Tutar").performTextClearance()
        composeTestRule.onNodeWithText("Tutar").performTextInput("17099")
        assertEquals(1_709_900L, latestValue)

        // 17099,10 → 1.709.910 kuruş
        composeTestRule.onNodeWithText("Tutar").performTextClearance()
        composeTestRule.onNodeWithText("Tutar").performTextInput("17099,10")
        assertEquals(1_709_910L, latestValue)

        // 1250,50 → 125.050 kuruş
        composeTestRule.onNodeWithText("Tutar").performTextClearance()
        composeTestRule.onNodeWithText("Tutar").performTextInput("1250,50")
        assertEquals(125_050L, latestValue)

        // 1709910 → 170.991.000 kuruş
        composeTestRule.onNodeWithText("Tutar").performTextClearance()
        composeTestRule.onNodeWithText("Tutar").performTextInput("1709910")
        assertEquals(170_991_000L, latestValue)

        // Pasting pre-formatted string: 17.099,10 → 1.709.910 kuruş
        composeTestRule.onNodeWithText("Tutar").performTextClearance()
        composeTestRule.onNodeWithText("Tutar").performTextInput("17.099,10")
        assertEquals(1_709_910L, latestValue)

        // Intermediate state with trailing comma: 17099,
        composeTestRule.onNodeWithText("Tutar").performTextClearance()
        composeTestRule.onNodeWithText("Tutar").performTextInput("17099,")
        assertEquals(1_709_900L, latestValue)
    }
}


