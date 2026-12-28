package com.bitcoinai.analyst

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Robolectric smoke test: starts the real MainActivity with the real Application container
 * and visits every bottom-navigation tab. Verifies the UI composes and navigates without crashing,
 * including when the network is unavailable (the dashboard then shows its error state).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = AnalystApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppSmokeTest {

    private val workManagerRule = TestRule { base: Statement, _: Description ->
        object : Statement() {
            override fun evaluate() {
                WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())
                base.evaluate()
            }
        }
    }

    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val chain: RuleChain = RuleChain.outerRule(workManagerRule).around(composeRule)

    @Test
    fun appStartsAndAllTabsRender() {
        composeRule.waitForIdle()
        // Header is always present on the dashboard, whatever the network state is.
        composeRule.onAllNodesWithText("Bitcoin AI Analyst").fetchSemanticsNodes().isNotEmpty().let { started ->
            assert(started) { "Dashboard header was not rendered" }
        }

        // Backtest tab
        composeRule.onNodeWithText("Backtest").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("History & backtesting").assertIsDisplayed()

        // Paper tab
        composeRule.onNodeWithText("Paper").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Paper trading").assertIsDisplayed()
        composeRule.onNodeWithText("Simulated portfolio").assertIsDisplayed()

        // Alerts tab
        composeRule.onNodeWithText("Alerts").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Alert rules").assertIsDisplayed()

        // About tab
        composeRule.onNodeWithText("About").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Data & about").assertIsDisplayed()
        composeRule.onNodeWithText("Data sources & cache").assertIsDisplayed()

        // Back to the dashboard
        composeRule.onNodeWithText("Dashboard").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("BTC/USDT spot · explainable market research").assertIsDisplayed()
    }
}
