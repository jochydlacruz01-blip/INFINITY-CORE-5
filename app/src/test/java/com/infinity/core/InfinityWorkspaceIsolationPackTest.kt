package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InfinityWorkspaceIsolationPackTest {
    private val ids = listOf("files_1", "notes_1", "files_2", "apps_2", "connect_3")
    private val workspaceById = mapOf(
        "files_1" to 1, "notes_1" to 1,
        "files_2" to 2, "apps_2" to 2, "connect_3" to 3
    )

    @Test
    fun activeWorkspaceOnlyListsItsOwnWindows() {
        assertEquals(listOf("files_1", "notes_1"), infinityWorkspaceWindowIds(ids, workspaceById, 1))
        assertEquals(listOf("files_2", "apps_2"), infinityWorkspaceWindowIds(ids, workspaceById, 2))
        assertEquals(listOf("connect_3"), infinityWorkspaceWindowIds(ids, workspaceById, 3))
    }

    @Test
    fun dockTasksIgnoreBlankUnknownAndDuplicateWindowIds() {
        assertEquals(
            listOf("files_1", "notes_1"),
            infinityDockWindowIds(
                listOf("files_1", "", "files_1", "unknown", "notes_1"),
                mapOf("files_1" to false, "notes_1" to true)
            )
        )
    }

    @Test
    fun workspaceWindowListRemovesDuplicateAndBlankIds() {
        assertEquals(
            listOf("files_1", "notes_1"),
            infinityWorkspaceWindowIds(
                listOf("files_1", "", "files_1", "notes_1"),
                workspaceById,
                1
            )
        )
    }

    @Test
    fun minimizeAllCannotAffectWindowsOutsideActiveWorkspace() {
        assertEquals(setOf("files_2", "apps_2"), infinityWorkspaceMinimizeTargets(ids, workspaceById, 2))
        assertEquals(setOf("connect_3"), infinityWorkspaceMinimizeTargets(ids, workspaceById, 3))
    }

    @Test
    fun switchingWorkspaceCannotRetainFocusFromPreviousWorkspace() {
        assertEquals(
            "apps_2",
            infinityResolveWorkspaceSwitchFocus(
                "files_1", ids, workspaceById, emptySet(), 2
            )
        )
    }

    @Test
    fun minimizedWindowsAreNeverSelectedAsWorkspaceFocus() {
        assertEquals(
            "notes_1",
            infinityResolveWorkspaceFocus(
                "files_1", ids, workspaceById, setOf("files_1"), 1
            )
        )
        assertNull(
            infinityResolveWorkspaceFocus(
                null, listOf("connect_3"), workspaceById, setOf("connect_3"), 3
            )
        )
    }

    @Test
    fun dockCloseAllTargetsOnlyInternalWindowsInActiveWorkspace() {
        assertEquals(
            listOf("files_2", "apps_2"),
            infinityDockCloseTargets(ids, workspaceById, 2)
        )
        assertEquals(
            listOf("connect_3"),
            infinityDockCloseTargets(ids, workspaceById, 3)
        )
        assertEquals(emptyList<String>(), infinityDockCloseTargets(emptyList(), workspaceById, 2))
    }
}
