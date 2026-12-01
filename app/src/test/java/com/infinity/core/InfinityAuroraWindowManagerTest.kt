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

    @Test fun movingWindowBetweenWorkspacesPreservesTheSingleLiveWindowRecord() {
        val backing = mutableListOf(
            DeskWindow("notes_1", "Notes", "notes", 42f, 80f, 500f, 400f,
                minimized = true, workspace = 1, maximized = true),
            DeskWindow("files_2", "Files", "files", 12f, 24f, workspace = 2)
        )
        val manager = InfinityAuroraWindowManager(backing)
        assertTrue(manager.moveToWorkspace("notes_1", 3))
        assertEquals(
            DeskWindow("notes_3", "Notes", "notes", 42f, 80f, 500f, 400f,
                minimized = true, workspace = 3, maximized = true),
            backing.first()
        )
        assertEquals("files_2", backing.last().id)
    }

    @Test fun moveRejectsMissingSameWorkspaceAndCollidingDestinationWithoutMutation() {
        val backing = mutableListOf(
            DeskWindow("notes_1", "Notes", "notes", 0f, 0f, workspace = 1),
            DeskWindow("notes_3", "Notes", "notes", 10f, 10f, workspace = 3)
        )
        val manager = InfinityAuroraWindowManager(backing)
        val before = backing.toList()
        assertFalse(manager.moveToWorkspace("missing", 2))
        assertFalse(manager.moveToWorkspace("notes_1", 1))
        assertFalse(manager.moveToWorkspace("notes_1", 3))
        assertEquals(before, backing)
    }

    @Test fun openOrRestoreUsesOneBackingCollectionAndNeverDuplicatesWindowKind() {
        val backing = mutableListOf<DeskWindow>()
        val manager = InfinityAuroraWindowManager(backing)
        val first = DeskWindow("notes_2", "Notes", "notes", 14f, 28f, workspace = 2)
        assertTrue(manager.openOrRestore(first))
        assertEquals(1, backing.size)
        assertEquals(first, backing.single())
        val attemptedDuplicate = DeskWindow("notes_2", "Replacement", "notes", 90f, 90f, workspace = 2)
        assertTrue(manager.openOrRestore(attemptedDuplicate))
        assertEquals(1, backing.size)
        assertEquals(first, backing.single())
    }

    @Test fun internalAppWindowsAreUniquePerPackageAndKeepIdentityAcrossWorkspaces() {
        val backing = mutableListOf<DeskWindow>()
        val manager = InfinityAuroraWindowManager(backing)
        val packageName = "com.example.productivity"
        val kind = infinityInternalAppWindowKind(packageName)
        val first = DeskWindow(
            id = infinityWindowIdentity(kind, 1),
            title = "Productivity",
            kind = kind,
            x = 12f,
            y = 24f,
            workspace = 1,
            appPackageName = packageName
        )
        assertTrue(manager.openOrRestore(first))
        assertTrue(manager.openOrRestore(first.copy(title = "Duplicate")))
        assertEquals(1, backing.size)
        assertEquals(packageName, backing.single().appPackageName)
        assertTrue(manager.moveToWorkspace(first.id, 2))
        assertEquals(infinityWindowIdentity(kind, 2), backing.single().id)
        assertEquals(packageName, backing.single().appPackageName)
    }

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

    @Test fun workspaceQueryNeverLeaksWindowsFromAnotherSpace() {
        val manager = InfinityAuroraWindowManager(windows())
        assertEquals(listOf("files-w1", "notes-w1"), manager.windowsInWorkspace(1).map { it.id })
        assertEquals(listOf("notes-w2"), manager.windowsInWorkspace(2).map { it.id })
        assertTrue(manager.windowsInWorkspace(3).isEmpty())
    }
}
