package com.infinity.core

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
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
import kotlin.math.abs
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
            .fetchSemanticsNode().config[SemanticsProperties.StateDescription]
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
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue("Swipe left must activate workspace 2", activeWorkspace() == 2)

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue("Second swipe left must activate workspace 3", activeWorkspace() == 3)

        // A further swipe cannot create a fourth workspace.
        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue("Workspace navigation must stop at workspace 3", activeWorkspace() == 3)

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertTrue("Swipe right must return to workspace 2", activeWorkspace() == 2)
    }

    private fun openNotesFromInfinityLauncher() {
        composeRule.onNodeWithTag("infinity-dock-infinity").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-start-app-notes").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun notesWindows_remainBoundToTheirOwningWorkspace() {
        moveToWorkspaceOne()
        openNotesFromInfinityLauncher()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertIsDisplayed()

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue(activeWorkspace() == 2)
        assertTrue("Notes window from workspace 1 must be hidden", composeRule.onAllNodesWithTag("infinity-window-notes-1").fetchSemanticsNodes().isEmpty())
        openNotesFromInfinityLauncher()
        composeRule.onNodeWithTag("infinity-window-notes-2").assertIsDisplayed()

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue(activeWorkspace() == 3)
        composeRule.onNodeWithTag("infinity-window-notes-1").assertDoesNotExist()
        assertTrue("Notes window from workspace 2 must be hidden", composeRule.onAllNodesWithTag("infinity-window-notes-2").fetchSemanticsNodes().isEmpty())

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertTrue(activeWorkspace() == 2)
        composeRule.onNodeWithTag("infinity-window-notes-2").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-window-notes-1").assertDoesNotExist()

        composeRule.onNodeWithTag("infinity-desktop-root")
            .performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertTrue(activeWorkspace() == 1)
        composeRule.onNodeWithTag("infinity-window-notes-1").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-window-notes-2").assertDoesNotExist()
    }

    @Test
    fun desktopDockAndShortcuts_arePresentInTheRenderedUi() {
        composeRule.onNodeWithTag("infinity-desktop-root").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-dock").assertIsDisplayed()
        listOf(
            "infinity-dock-home",
            "infinity-dock-files",
            "infinity-dock-infinity",
            "infinity-dock-store",
            "infinity-dock-settings",
            "infinity-dock-security",
            "infinity-dock-chrome",
            "infinity-dock-zoom",
            "infinity-dock-separator",
            "infinity-dock-trash"
        ).forEach { tag -> composeRule.onNodeWithTag(tag).assertIsDisplayed() }

        val shortcuts = composeRule
            .onAllNodesWithTag("infinity-desktop-shortcut-files", useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue("The desktop must render its Files shortcut", shortcuts.isNotEmpty())
    }

    @Test
    fun dockCapsule_isCenteredBottomAndKeepsTheApprovedActionOrder() {
        val root = composeRule.onNodeWithTag("infinity-desktop-root")
            .fetchSemanticsNode().boundsInRoot
        val dock = composeRule.onNodeWithTag("infinity-dock")
            .fetchSemanticsNode().boundsInRoot
        assertTrue("Dock capsule must be horizontally centered", abs(dock.center.x - root.center.x) <= 2f)
        assertTrue("Dock capsule must float above the bottom edge", dock.bottom < root.bottom)

        val orderedTags = listOf(
            "infinity-dock-home",
            "infinity-dock-files",
            "infinity-dock-infinity",
            "infinity-dock-store",
            "infinity-dock-settings",
            "infinity-dock-security",
            "infinity-dock-chrome",
            "infinity-dock-zoom",
            "infinity-dock-separator",
            "infinity-dock-trash"
        )
        val centers = orderedTags.map { tag ->
            composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.center.x
        }
        assertTrue(
            "Dock actions, separator and Trash must remain in the approved left-to-right order",
            centers.zipWithNext().all { (left, right) -> left < right }
        )
    }

    @Test
    fun dockVisibility_canHideAndRestoreFromControlCenter() {
        moveToWorkspaceOne()
        composeRule.onNodeWithTag("infinity-dock").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-dock-settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-dock-visibility-toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-dock").assertDoesNotExist()
        composeRule.onNodeWithTag("infinity-dock-show").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-dock-show").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-dock").assertIsDisplayed()
    }

    @Test
    fun dockVisibility_isPersistedIndependentlyAcrossWorkspaces() {
        moveToWorkspaceOne()
        composeRule.onNodeWithTag("infinity-dock-settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-dock-visibility-toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-dock").assertDoesNotExist()

        composeRule.onNodeWithTag("infinity-desktop-root").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue("Workspace 2 must retain its own visible Dock", activeWorkspace() == 2)
        composeRule.onNodeWithTag("infinity-dock").assertIsDisplayed()

        composeRule.onNodeWithTag("infinity-dock-settings").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-dock-visibility-toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-dock").assertDoesNotExist()

        composeRule.onNodeWithTag("infinity-desktop-root").performTouchInput { swipeRight() }
        composeRule.waitForIdle()
        assertTrue("Workspace 1 must remain hidden after switching back", activeWorkspace() == 1)
        composeRule.onNodeWithTag("infinity-dock-show").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-dock-show").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-dock").assertIsDisplayed()

        composeRule.onNodeWithTag("infinity-desktop-root").performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertTrue("Workspace 2 must remain hidden after switching back", activeWorkspace() == 2)
        composeRule.onNodeWithTag("infinity-dock-show").assertIsDisplayed()
        composeRule.onNodeWithTag("infinity-dock-show").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("infinity-dock").assertIsDisplayed()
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
