package com.infinity.core

import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertTrue

/**
 * Real-device UI acceptance for BEYOND LIMITS workspace navigation and window isolation.
 * These tests are compiled in CI but must be executed on a connected Android device
 * before desktop hardware acceptance can be declared complete.
 */
@RunWith(AndroidJUnit4::class)
class InfinityBeyondLimitsDesktopUiInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun threeWorkspaces_switchAndExposeOnlyTheSelectedWorkspace() {
        composeRule.onNodeWithTag("infinity-desktop-root").assertIsDisplayed()

        val first = composeRule.onNodeWithTag("infinity-workspace-selector-1")
        val second = composeRule.onNodeWithTag("infinity-workspace-selector-2")
        val third = composeRule.onNodeWithTag("infinity-workspace-selector-3")

        first.assertIsDisplayed().assertIsSelected()
        second.assertIsDisplayed().assertIsNotSelected()
        third.assertIsDisplayed().assertIsNotSelected()

        second.performClick()
        composeRule.waitForIdle()
        second.assertIsSelected()
        first.assertIsNotSelected()

        third.performClick()
        composeRule.waitForIdle()
        third.assertIsSelected()
        second.assertIsNotSelected()

        first.performClick()
        composeRule.waitForIdle()
        first.assertIsSelected()
        third.assertIsNotSelected()
    }

    @Test
    fun notesWindows_remainBoundToTheirOwningWorkspace() {
        composeRule.onNodeWithTag("infinity-workspace-selector-1").performClick()
        composeRule.onNodeWithTag("infinity-dock-notes").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertIsDisplayed()

        composeRule.onNodeWithTag("infinity-workspace-selector-2").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertDoesNotExist()

        composeRule.onNodeWithTag("infinity-dock-notes").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-2").assertIsDisplayed()

        composeRule.onNodeWithTag("infinity-workspace-selector-3").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertDoesNotExist()
        composeRule.onNodeWithTag("infinity-window-notes-2").assertDoesNotExist()

        composeRule.onNodeWithTag("infinity-workspace-selector-1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-window-notes-2").assertDoesNotExist()
    }

    @Test
    fun desktopDockAndShortcuts_arePresentInTheRenderedUi() {
        composeRule.onNodeWithTag("infinity-desktop-root").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-dock").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-dock-home").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-dock-notes").assertIsDisplayed()

        val shortcuts = composeRule
            .onAllNodesWithTag("infinity-desktop-shortcut-files", useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue("The desktop must render its Files shortcut", shortcuts.isNotEmpty())
    }

    @Test
    fun desktopAndDock_surviveLandscapeRotation() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        try {
            device.setOrientationLeft()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("infinity-desktop-root").assertIsDisplayed()
            composeRule.onNodeWithTag("infinity-dock").assertIsDisplayed()
        } finally {
            device.unfreezeRotation()
            composeRule.waitForIdle()
        }
    }
}
