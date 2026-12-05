package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityAuroraWindowManagerTest {
    private fun windows() = mutableListOf(
        DeskWindow("files-w1", "Files", "files", 10f, 20f, workspace = 1),
        DeskWindow("notes-w1", "Notes", "notes", 30f, 40f, workspace = 1, minimized = true),
        DeskWindow("notes-w2", "Notes", "notes", 50f, 60f, workspace = 2)
    )

    @Test fun managerMutatesTheSingleBackingCollectionAndRaisesFocusedWindow() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)
        assertTrue(manager.restore("notes-w1"))
        assertEquals(listOf("files-w1", "notes-w2", "notes-w1"), backing.map { it.id })
        assertFalse(backing.last().minimized)
    }

    @Test fun minimizeAndRestorePreserveGeometryAndWorkspace() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)
        assertTrue(manager.restore("notes-w1"))
        val restored = backing.first { it.id == "notes-w1" }
        assertTrue(manager.minimize("notes-w1"))
        assertEquals(restored.copy(minimized = true), backing.first { it.id == "notes-w1" })
        assertTrue(manager.restore("notes-w1"))
        assertEquals(restored, backing.first { it.id == "notes-w1" })
    }

    @Test fun maximizeToggleDoesNotAffectOtherWindows() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)
        assertTrue(manager.toggleMaximized("files-w1"))
        assertTrue(backing.first { it.id == "files-w1" }.maximized)
        assertFalse(backing.first { it.id == "notes-w2" }.maximized)
        assertTrue(manager.toggleMaximized("files-w1"))
        assertFalse(backing.first { it.id == "files-w1" }.maximized)
    }

    @Test fun closeRemovesOnlyTheRequestedWindow() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)
        assertTrue(manager.close("notes-w1"))
        assertEquals(listOf("files-w1", "notes-w2"), backing.map { it.id })
        assertFalse(manager.close("missing"))
    }

    @Test fun closeAllIsScopedToRequestedWorkspace() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)

        assertEquals(2, manager.closeAll(workspace = 1))
        assertEquals(listOf("notes-w2"), backing.map { it.id })
    }

    @Test fun closeAllWithoutWorkspaceClosesEveryManagedWindow() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)

        assertEquals(3, manager.closeAll())
        assertTrue(backing.isEmpty())
    }

    @Test fun minimizeAllHonorsRequestedIdsAcrossWorkspaces() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)
        assertEquals(2, manager.minimizeAll(setOf("files-w1", "notes-w2")))
        assertTrue(backing.all { it.minimized })
        assertEquals(0, manager.minimizeAll(setOf("files-w1", "notes-w2")))
    }

    @Test fun focusingVisibleWindowRaisesItWithoutChangingItsGeometry() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)
        val original = backing.first { it.id == "files-w1" }

        assertTrue(manager.focus("files-w1"))

        assertEquals("files-w1", backing.last().id)
        assertEquals(original.copy(), backing.last())
        assertFalse(manager.focus("notes-w1"))
        assertEquals("files-w1", backing.last().id)
    }

    @Test fun restoringMinimizedWindowRaisesItAndPreservesOtherWorkspaceOrder() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)

        assertTrue(manager.restore("notes-w1"))

        assertEquals(listOf("files-w1", "notes-w2", "notes-w1"), backing.map { it.id })
        assertEquals(2, backing.count { it.workspace == 1 })
        assertEquals(1, backing.count { it.workspace == 2 })
        assertFalse(backing.last().minimized)
    }

    @Test fun closingFocusedWindowLeavesRemainingWindowGeometryUntouched() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)
        val remaining = backing.filter { it.id != "files-w1" }

        assertTrue(manager.close("files-w1"))

        assertEquals(remaining, backing.toList())
        assertFalse(manager.close("files-w1"))
    }

    @Test fun focusCannotRaiseAWindowFromAnotherWorkspace() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)
        val originalOrder = backing.map { it.id }

        assertFalse(manager.focus("notes-w2", workspace = 1))
        assertEquals(originalOrder, backing.map { it.id })

        assertTrue(manager.focus("notes-w2", workspace = 2))
        assertEquals("notes-w2", backing.last().id)
    }

    @Test fun workspaceQueryNeverLeaksWindowsFromAnotherSpace() {
        val manager = InfinityAuroraWindowManager(windows())
        assertEquals(listOf("files-w1", "notes-w1"), manager.windowsInWorkspace(1).map { it.id })
        assertEquals(listOf("notes-w2"), manager.windowsInWorkspace(2).map { it.id })
        assertTrue(manager.windowsInWorkspace(3).isEmpty())
    }

    @Test fun restoreAndMinimizeCannotMutateAnotherWorkspaceWhenScoped() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)
        val otherWorkspace = backing.first { it.id == "notes-w2" }

        assertFalse(manager.restore("notes-w2", workspace = 1))
        assertFalse(manager.minimize("notes-w2", workspace = 1))
        assertEquals(otherWorkspace, backing.first { it.id == "notes-w2" })
        assertTrue(manager.restore("notes-w2", workspace = 2))
        assertTrue(manager.minimize("notes-w2", workspace = 2))
    }

    @Test fun maximizeAndCloseRespectWorkspaceScope() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)

        assertFalse(manager.toggleMaximized("notes-w2", workspace = 1))
        assertFalse(manager.close("notes-w2", workspace = 1))
        assertTrue(backing.any { it.id == "notes-w2" })
        assertTrue(manager.toggleMaximized("notes-w2", workspace = 2))
        assertTrue(manager.close("notes-w2", workspace = 2))
        assertFalse(backing.any { it.id == "notes-w2" })
    }

    @Test fun minimizeAllCanBeRestrictedToOneWorkspace() {
        val backing = windows()
        val manager = InfinityAuroraWindowManager(backing)

        assertEquals(1, manager.minimizeAll(setOf("files-w1", "notes-w2"), workspace = 1))
        assertTrue(backing.first { it.id == "files-w1" }.minimized)
        assertFalse(backing.first { it.id == "notes-w2" }.minimized)
    }

    @Test fun focusRaisesOnlyTheMatchingWorkspaceWhenLegacyIdsAreDuplicated() {
        val firstWorkspace = DeskWindow("legacy-notes", "Notes one", "notes", 10f, 20f, workspace = 1)
        val secondWorkspace = DeskWindow("legacy-notes", "Notes two", "notes", 50f, 60f, workspace = 2)
        val backing = mutableListOf(firstWorkspace, secondWorkspace, DeskWindow("files-w1", "Files", "files", 0f, 0f))
        val manager = InfinityAuroraWindowManager(backing)

        assertTrue(manager.focus("legacy-notes", workspace = 1))

        assertEquals(listOf(secondWorkspace, DeskWindow("files-w1", "Files", "files", 0f, 0f), firstWorkspace), backing)
        assertEquals(1, backing.count { it.workspace == 1 && it.id == "legacy-notes" })
        assertEquals(1, backing.count { it.workspace == 2 && it.id == "legacy-notes" })
    }
}
