package com.infinity.core

/** Canonical AURORA window record shared by the desktop and lifecycle manager. */
internal data class DeskWindow(
    val id: String,
    val title: String,
    val kind: String,
    val x: Float,
    val y: Float,
    val width: Float = 370f,
    val height: Float = 330f,
    val minimized: Boolean = false,
    val workspace: Int = 1,
    val maximized: Boolean = false
)

/**
 * Coordinates AURORA lifecycle operations against the desktop's existing mutable list.
 * It intentionally does not allocate a second window collection or mirror window state.
 */
internal class InfinityAuroraWindowManager(
    private val windows: MutableList<DeskWindow>
) {
    fun focus(windowId: String, workspace: Int? = null): Boolean {
        val index = windows.indexOfFirst {
            it.id == windowId && !it.minimized &&
                (workspace == null || it.workspace == infinityNormalizeWorkspace(workspace))
        }
        if (index < 0) return false
        // Move the exact matching record, not every record sharing its ID. Workspace
        // is part of window identity, so even malformed/legacy duplicate IDs cannot
        // reorder a different desktop.
        val target = windows.removeAt(index)
        windows.add(target)
        return true
    }

    fun restore(windowId: String, workspace: Int? = null): Boolean {
        val index = windows.indexOfFirst {
            it.id == windowId && (workspace == null || it.workspace == infinityNormalizeWorkspace(workspace))
        }
        if (index < 0) return false
        windows[index] = windows[index].copy(minimized = false)
        focus(windowId, workspace)
        return true
    }

    fun minimize(windowId: String, workspace: Int? = null): Boolean {
        val index = windows.indexOfFirst {
            it.id == windowId && (workspace == null || it.workspace == infinityNormalizeWorkspace(workspace))
        }
        if (index < 0) return false
        windows[index] = windows[index].copy(minimized = true)
        return true
    }

    fun toggleMaximized(windowId: String, workspace: Int? = null): Boolean {
        val index = windows.indexOfFirst {
            it.id == windowId && !it.minimized &&
                (workspace == null || it.workspace == infinityNormalizeWorkspace(workspace))
        }
        if (index < 0) return false
        windows[index] = windows[index].copy(maximized = !windows[index].maximized)
        focus(windowId, workspace)
        return true
    }

    fun close(windowId: String, workspace: Int? = null): Boolean = windows.removeAll {
        it.id == windowId && (workspace == null || it.workspace == infinityNormalizeWorkspace(workspace))
    }

    /** Close every INFINITY-managed window in one workspace without touching other desktops. */
    fun closeAll(workspace: Int? = null): Int {
        val before = windows.size
        windows.removeAll { workspace == null || it.workspace == infinityNormalizeWorkspace(workspace) }
        return before - windows.size
    }

    fun minimizeAll(windowIds: Set<String>, workspace: Int? = null): Int {
        var changed = 0
        windows.indices.forEach { index ->
            if (windows[index].id in windowIds && !windows[index].minimized &&
                (workspace == null || windows[index].workspace == infinityNormalizeWorkspace(workspace))) {
                windows[index] = windows[index].copy(minimized = true)
                changed++
            }
        }
        return changed
    }

    fun windowsInWorkspace(workspace: Int): List<DeskWindow> =
        windows.filter { it.workspace == infinityNormalizeWorkspace(workspace) }
}
