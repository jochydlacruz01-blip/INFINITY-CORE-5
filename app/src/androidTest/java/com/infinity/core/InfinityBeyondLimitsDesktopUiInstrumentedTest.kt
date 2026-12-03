package com.infinity.core

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real-device UI acceptance for BEYOND LIMITS workspace navigation and window isolation.
 * CI compiles this suite; it must run on connected Android hardware before acceptance.
 */
@RunWith(AndroidJUnit4::class)
class InfinityBeyondLimitsDesktopUiInstrumentedTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun activeWorkspace(): Int {
        val description = composeRule.onNodeWithTag("infinity-desktop-root")
            .fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)
            ?: error("The desktop root must expose its active workspace")
        return description.substringAfter("workspace:").toInt()
    }

    private fun moveToWorkspaceOne() {
        repeat(2) {
            if (activeWorkspace() > 1) {
                composeRule.onNodeWithTag("infinity-desktop-root")
                    .performTouchInput { swipeRight() }
                composeRule.waitForIdle()
            }
        }
        assertTrue("Workspace navigation must reach workspace 1", activeWorkspace() == 1)
    }

    @Test
    fun threeWorkspaces_swipeBetweenAllSpacesAndRespectBoundaries() {
        composeRule.onNodeWithTag("infinity-desktop-root").assertIsDisplayed()
        moveToWorkspaceOne()

        composeRule.onNodeWithTag("infinity-desktop-root")
            .assert(hasStateDescription("workspace:1"))
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-desktop-root")
            .assert(hasStateDescription("workspace:2"))

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-desktop-root")
            .assert(hasStateDescription("workspace:3"))

        // A further swipe cannot create a fourth workspace.
        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-desktop-root")
            .assert(hasStateDescription("workspace:3"))

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-desktop-root")
            .assert(hasStateDescription("workspace:2"))
    }

    @Test
    fun notesWindows_remainBoundToTheirOwningWorkspace() {
        moveToWorkspaceOne()
        composeRule.onNodeWithTag("infinity-dock-notes").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertIsDisplayed()

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertDoesNotExist()
        composeRule.onNodeWithTag("infinity-dock-notes").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-2").assertIsDisplayed()

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertDoesNotExist()
        composeRule.onNodeWithTag("infinity-window-notes-2").assertDoesNotExist()

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-window-notes-2").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertDoesNotExist()

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeRight() }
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
