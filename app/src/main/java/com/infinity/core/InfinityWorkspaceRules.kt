package com.infinity.core

/** Keeps workspace selection within the three supported desktop spaces. */
internal fun infinityNormalizeWorkspace(target: Int): Int = target.coerceIn(1, 3)

/** Stable identity prevents duplicate module windows within one workspace. */
internal fun infinityWindowIdentity(kind: String, workspace: Int): String =
    "${kind}_${infinityNormalizeWorkspace(workspace)}"

/** Restored IDs must match the canonical kind/workspace key used by window activation. */
internal fun infinityNormalizeRestoredWindowId(savedId: String?, kind: String, workspace: Int): String {
    val canonicalId = infinityWindowIdentity(kind, workspace)
    return savedId?.trim()?.takeIf { it == canonicalId } ?: canonicalId
}

/** Rejects blank window types and canonicalizes identity tokens for stable matching. */
internal fun infinityCanonicalWindowKind(kind: String?): String? {
    val normalized = kind?.trim()?.lowercase(java.util.Locale.ROOT)
        ?.filter { it.isLetterOrDigit() || it == '_' || it == '-' }
        ?.take(64)
        ?.takeIf { it.isNotBlank() }
    return normalized
}

/** Builds a stable identity only from a usable canonical window kind. */
internal fun infinitySafeWindowIdentity(kind: String?, workspace: Int): String? =
    infinityCanonicalWindowKind(kind)?.let { infinityWindowIdentity(it, workspace) }

/** Keep current focus when valid; otherwise activate the most recently listed eligible window. */
internal fun infinityResolveFocusedWindow(currentId: String?, eligibleIds: List<String>): String? =
    currentId?.takeIf { it in eligibleIds } ?: eligibleIds.lastOrNull()

/** Dock task list only includes windows belonging to the active workspace. */
internal fun infinityDockWindowIds(windowIds: List<String>, minimizedById: Map<String, Boolean>): List<String> =
    windowIds.asSequence()
        .filter { it.isNotBlank() && it in minimizedById }
        .distinct()
        .toList()

/** Caps task shortcuts so they do not crowd primary Dock actions; overflow remains reachable through ORBIT. */
internal fun infinityDockVisibleTaskLimit(availableWidthDp: Float): Int = when {
    !availableWidthDp.isFinite() || availableWidthDp < 600f -> 1
    availableWidthDp < 720f -> 2
    availableWidthDp < 960f -> 3
    else -> 5
}

/** Counts hidden task shortcuts without allowing invalid or negative counts. */
internal fun infinityDockHiddenTaskCount(totalTasks: Int, visibleTasks: Int): Int =
    (totalTasks.coerceAtLeast(0) - visibleTasks.coerceAtLeast(0)).coerceAtLeast(0)

/** Shows the newest tasks first, matching AURORA's last-drawn-is-front z-order. */
internal fun infinityDockVisibleTaskIds(orderedTaskIds: List<String>, maxVisibleTasks: Int): List<String> =
    orderedTaskIds.takeLast(maxVisibleTasks.coerceAtLeast(0))

/** Persisted window state used to detect meaningful changes without writing on every drag frame. */
internal data class InfinityWindowSnapshotEntry(
    val id: String,
    val title: String,
    val kind: String,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val minimized: Boolean,
    val workspace: Int,
    val maximized: Boolean
)

/** Stable key includes metadata, geometry, visibility, workspace, maximization and z-order. */
internal fun infinityWindowSnapshotKey(entries: List<InfinityWindowSnapshotEntry>): String =
    entries.joinToString(separator = ";") { entry ->
        buildString {
            append(entry.id.length).append(':').append(entry.id).append('|')
            append(entry.title.length).append(':').append(entry.title).append('|')
            append(entry.kind.length).append(':').append(entry.kind).append('|')
            append(entry.x.toBits()).append('|')
            append(entry.y.toBits()).append('|')
            append(entry.width.toBits()).append('|')
            append(entry.height.toBits()).append('|')
            append(entry.minimized).append('|')
            append(entry.workspace).append('|')
            append(entry.maximized)
        }
    }

/** Wait for short geometry gestures to settle before committing the window snapshot. */
internal const val INFINITY_WINDOW_PERSISTENCE_DEBOUNCE_MS = 250L

/** Phone-adapted windows must retain the original desktop geometry for later restoration. */
internal fun infinityWindowGeometryNormalizationEnabled(availableWidthDp: Float): Boolean =
    availableWidthDp.isFinite() && availableWidthDp >= 600f

/** Window geometry controls are available only when a desktop/tablet viewport can use them. */
internal fun infinityWindowGeometryControlsVisible(availableWidthDp: Float): Boolean =
    infinityWindowGeometryNormalizationEnabled(availableWidthDp)

/** Maximized and phone-adapted windows must not mutate their saved desktop geometry. */
internal fun infinityWindowCanManipulateGeometry(isMaximized: Boolean, availableWidthDp: Float): Boolean =
    !isMaximized && infinityWindowGeometryNormalizationEnabled(availableWidthDp)

/** Dock tap toggles minimization only for the currently focused, visible task. */
internal fun infinityDockTapMinimizes(taskId: String, currentFocusId: String?, minimized: Boolean): Boolean =
    !minimized && taskId == currentFocusId

/** Compact, readable Dock labels: normalize whitespace and add an ellipsis when needed. */
internal fun infinityDockLabel(title: String, maxLength: Int = 10): String {
    val clean = title.trim().replace(Regex("\\s+"), " ")
    val limit = maxLength.coerceAtLeast(2)
    return if (clean.length <= limit) clean.uppercase(java.util.Locale.ROOT)
    else clean.take(limit - 1).trimEnd().uppercase(java.util.Locale.ROOT) + "…"
}


/** Resolves a horizontal desktop swipe without allowing navigation beyond the three workspaces. */
internal fun infinityWorkspaceForHorizontalSwipe(
    activeWorkspace: Int,
    horizontalDistancePx: Float,
    thresholdPx: Float
): Int? {
    if (!horizontalDistancePx.isFinite() || !thresholdPx.isFinite() || thresholdPx <= 0f) return null
    if (kotlin.math.abs(horizontalDistancePx) < thresholdPx) return null
    val active = infinityNormalizeWorkspace(activeWorkspace)
    val target = if (horizontalDistancePx < 0f) active + 1 else active - 1
    return target.takeIf { it in 1..3 }
}

/** Filters desktop window IDs to the requested normalized workspace. */
internal fun infinityWorkspaceWindowIds(windowIds: List<String>, workspaceById: Map<String, Int>, activeWorkspace: Int): List<String> {
    val target = infinityNormalizeWorkspace(activeWorkspace)
    return windowIds.asSequence()
        .filter { it.isNotBlank() && workspaceById[it]?.let(::infinityNormalizeWorkspace) == target }
        .distinct()
        .toList()
}

/** Counts only windows in one workspace, keeping cascade placement independent across spaces. */
internal fun infinityWorkspaceWindowCount(
    windowIds: List<String>,
    workspaceById: Map<String, Int>,
    targetWorkspace: Int
): Int = infinityWorkspaceWindowIds(windowIds, workspaceById, targetWorkspace).size

/** Returns only the windows that a workspace-scoped "minimize all" action may affect. */
internal fun infinityWorkspaceMinimizeTargets(
    windowIds: List<String>,
    workspaceById: Map<String, Int>,
    activeWorkspace: Int
): Set<String> = infinityWorkspaceWindowIds(windowIds, workspaceById, activeWorkspace).toSet()

/** Selects focus only among non-minimized windows in the normalized target workspace. */
internal fun infinityResolveWorkspaceFocus(
    currentId: String?,
    orderedIds: List<String>,
    workspaceById: Map<String, Int>,
    minimizedIds: Set<String>,
    targetWorkspace: Int
): String? {
    val eligible = infinityWorkspaceWindowIds(orderedIds, workspaceById, targetWorkspace)
        .filterNot { it in minimizedIds }
    return infinityResolveFocusedWindow(currentId, eligible)
}

/** Dock activation policy: restore minimized or unfocused tasks; minimize only the focused visible task. */
internal fun infinityDockResolveActivation(taskId: String, currentFocusId: String?, minimized: Boolean): String? =
    if (minimized || taskId != currentFocusId) taskId else null

/** Focus fallback for workspace switching: retain focus only if eligible in the target space. */
internal fun infinityResolveWorkspaceSwitchFocus(
    currentId: String?, orderedIds: List<String>, workspaceById: Map<String, Int>, minimizedIds: Set<String>, targetWorkspace: Int
): String? = infinityResolveWorkspaceFocus(currentId, orderedIds, workspaceById, minimizedIds, targetWorkspace)


/** Recovers persisted window coordinates from corrupt, non-finite or extreme values. */
internal fun infinityNormalizeWindowCoordinate(
    value: Float,
    fallback: Float,
    minimum: Float = -500f,
    maximum: Float = 5000f
): Float {
    val safeFallback = fallback.takeIf { it.isFinite() } ?: 0f
    val lower = minimum.takeIf { it.isFinite() } ?: -500f
    val upper = maximum.takeIf { it.isFinite() && it >= lower } ?: lower
    return (value.takeIf { it.isFinite() } ?: safeFallback).coerceIn(lower, upper)
}

/** Restores valid persisted window dimensions while enforcing the supported size range. */
internal fun infinityNormalizeWindowDimension(
    value: Float,
    fallback: Float,
    minimum: Float,
    maximum: Float
): Float {
    val lower = minimum.takeIf { it.isFinite() && it > 0f } ?: 1f
    val upper = maximum.takeIf { it.isFinite() && it >= lower } ?: lower
    // Clamp the fallback too: corrupt persisted geometry must never escape the
    // supported range merely because both the saved value and fallback are invalid.
    val safeFallback = (fallback.takeIf { it.isFinite() } ?: lower).coerceIn(lower, upper)
    return (value.takeIf { it.isFinite() } ?: safeFallback).coerceIn(lower, upper)
}


/** Keeps focus valid after closing a window, choosing the most recent visible task in the active workspace. */
internal fun infinityResolveFocusAfterWindowDeactivation(
    removedId: String,
    currentId: String?,
    orderedIds: List<String>,
    workspaceById: Map<String, Int>,
    minimizedIds: Set<String>,
    activeWorkspace: Int
): String? {
    val preferred = currentId?.takeIf { it != removedId }
    return infinityResolveWorkspaceFocus(
        preferred, orderedIds, workspaceById, minimizedIds, activeWorkspace
    )
}

/** Restores the last focused task only when it is visible in the active workspace. */
internal fun infinityResolveRestoredWindowFocus(
    savedFocusId: String?,
    orderedIds: List<String>,
    workspaceById: Map<String, Int>,
    minimizedIds: Set<String>,
    activeWorkspace: Int
): String? = infinityResolveWorkspaceFocus(
    savedFocusId, orderedIds, workspaceById, minimizedIds, activeWorkspace
)


/** Avoids resetting focus, gestures and open desktop panels when selecting the active workspace again. */
internal fun infinityWorkspaceChangeRequired(currentWorkspace: Int, requestedWorkspace: Int): Boolean =
    infinityNormalizeWorkspace(currentWorkspace) != infinityNormalizeWorkspace(requestedWorkspace)


/** Keeps the workspace selector clear of a bottom-positioned Dock. */
internal fun infinityWorkspaceSwitcherBottomPaddingDp(
    availableHeightDp: Float,
    dockTopDp: Float,
    dockVisible: Boolean,
    dockAtBottom: Boolean,
    edgeGapDp: Float = 14f
): Float {
    val safeGap = edgeGapDp.takeIf { it.isFinite() && it >= 0f } ?: 14f
    if (!dockVisible || !dockAtBottom ||
        !availableHeightDp.isFinite() || availableHeightDp <= 0f ||
        !dockTopDp.isFinite()
    ) return safeGap
    val dockReservedHeight = (availableHeightDp - dockTopDp).coerceIn(0f, availableHeightDp)
    return dockReservedHeight + safeGap
}

/** Captures exact preference values so a failed workspace transfer can roll back safely. */
internal fun infinityWorkspaceNoteRollbackValues(
    sourceKey: String,
    destinationKey: String,
    sourceValue: String,
    destinationValue: String?
): Map<String, String?> {
    require(sourceKey.isNotBlank() && destinationKey.isNotBlank())
    require(sourceKey != destinationKey)
    return linkedMapOf(sourceKey to sourceValue, destinationKey to destinationValue)
}

/** Chooses a free recovery slot without overwriting an earlier malformed snapshot. */
internal fun infinityNextWindowRecoveryBackupKey(
    existingKeys: Set<String>,
    maxBackups: Int = 5
): String? {
    val limit = maxBackups.coerceAtLeast(0)
    if (limit == 0) return null
    for (index in 1..limit) {
        val key = if (index == 1) "saved_windows_recovery_backup"
        else "saved_windows_recovery_backup_$index"
        if (key !in existingKeys) return key
    }
    return null
}
