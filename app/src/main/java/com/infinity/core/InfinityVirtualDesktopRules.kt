package com.infinity.core

internal const val INFINITY_VIRTUAL_DESKTOP_COUNT = 3

internal data class InfinityWorkspaceTool(
    val id: String,
    val label: String,
    val glyph: String
)

internal data class InfinityWorkspaceExperience(
    val title: String,
    val eyebrow: String,
    val purpose: String,
    val tools: List<InfinityWorkspaceTool>
)

/** Purpose-built starter toolsets; each shortcut opens a native INFINITY module. */
internal fun infinityVirtualDesktopExperience(workspace: Int): InfinityWorkspaceExperience = when (infinityNormalizeWorkspace(workspace)) {
    1 -> InfinityWorkspaceExperience(
        title = "COMMAND CENTER",
        eyebrow = "CONTROL • SISTEMA • CONEXIÓN",
        purpose = "Tu centro de mando para coordinar el dispositivo y tus sesiones",
        tools = listOf(
            InfinityWorkspaceTool("files", "Archivos", "▣"),
            InfinityWorkspaceTool("apps", "Aplicaciones", "▤"),
            InfinityWorkspaceTool("settings", "Sistema", "⬡"),
            InfinityWorkspaceTool("connect", "Conectar PC", "◉")
        )
    )
    2 -> InfinityWorkspaceExperience(
        title = "WORKSTATION",
        eyebrow = "PRODUCTIVIDAD • PROYECTOS • DOCUMENTOS",
        purpose = "Un entorno enfocado en crear, organizar y completar trabajo",
        tools = listOf(
            InfinityWorkspaceTool("notes", "Notas", "✎"),
            InfinityWorkspaceTool("files", "Documentos", "▣"),
            InfinityWorkspaceTool("apps", "Herramientas", "▤"),
            InfinityWorkspaceTool("connect", "Escritorio PC", "◉")
        )
    )
    else -> InfinityWorkspaceExperience(
        title = "PERSONAL HUB",
        eyebrow = "PERSONAL • ORGANIZACIÓN • EXPERIENCIA",
        purpose = "Tu espacio privado para organizar aplicaciones y contenido personal",
        tools = listOf(
            InfinityWorkspaceTool("apps", "Mis apps", "▤"),
            InfinityWorkspaceTool("notes", "Ideas", "✎"),
            InfinityWorkspaceTool("files", "Mis archivos", "▣"),
            InfinityWorkspaceTool("settings", "Preferencias", "⬡")
        )
    )
}


internal data class InfinityVirtualDesktopProfile(
    val id: Int,
    val name: String,
    val wallpaperUri: String? = null,
    val backgroundPreset: String = "interstellar"
)

internal fun infinityDefaultVirtualDesktopName(workspace: Int): String = when (infinityNormalizeWorkspace(workspace)) {
    1 -> "PRINCIPAL"
    2 -> "TRABAJO"
    else -> "PERSONAL"
}

internal fun infinityNormalizeVirtualDesktopName(value: String?, workspace: Int): String {
    val normalized = value.orEmpty().trim().replace(Regex("\\s+"), " ").take(24)
    return normalized.ifBlank { infinityDefaultVirtualDesktopName(workspace) }
}

/** Resolves a persisted custom label while preserving a stable default for each desktop. */
internal fun infinityVirtualDesktopDisplayName(savedName: String?, workspace: Int): String =
    infinityNormalizeVirtualDesktopName(savedName, workspace)

internal fun infinityVirtualDesktopNameKey(workspace: Int): String =
    "workspace_${infinityNormalizeWorkspace(workspace)}_name"

internal fun infinityVirtualDesktopWallpaperKey(workspace: Int): String =
    "workspace_${infinityNormalizeWorkspace(workspace)}_wallpaper_uri"

internal fun infinityVirtualDesktopBackgroundPresetKey(workspace: Int): String =
    "workspace_${infinityNormalizeWorkspace(workspace)}_background_preset"

internal fun infinityVirtualDesktopThemeKey(workspace: Int): String =
    "workspace_${infinityNormalizeWorkspace(workspace)}_theme_choice"

internal fun infinityVirtualDesktopIconPackKey(workspace: Int): String =
    "workspace_${infinityNormalizeWorkspace(workspace)}_icon_pack"

internal fun infinityVirtualDesktopAppearanceKey(workspace: Int): String =
    "workspace_${infinityNormalizeWorkspace(workspace)}_appearance"

internal fun infinityVirtualDesktopDefaultTheme(workspace: Int): String = when (infinityNormalizeWorkspace(workspace)) {
    1 -> "midnight"
    2 -> "ocean"
    else -> "violet"
}

internal fun infinityVirtualDesktopDefaultIconPack(workspace: Int): String = when (infinityNormalizeWorkspace(workspace)) {
    1 -> "infinity"
    2 -> "windows11"
    else -> "aurora"
}

internal fun infinityVirtualDesktopDefaultAppearance(workspace: Int): String = "dark"

internal fun infinityVirtualDesktopDefaultBackground(workspace: Int): String = when (infinityNormalizeWorkspace(workspace)) {
    1 -> "interstellar"
    2 -> "aurora"
    else -> "punk"
}

/** Resolve a workspace-scoped setting; legacy values migrate only for the exact primary workspace ID. */
internal fun infinityResolveWorkspacePreference(
    workspace: Int,
    workspaceValue: String?,
    legacyGlobalValue: String?,
    defaultValue: String
): String = workspaceValue ?: if (workspace == 1) {
    legacyGlobalValue ?: defaultValue
} else {
    defaultValue
}

internal fun infinityResolveLegacyWorkspaceOneWallpaper(
    workspace: Int,
    workspaceWallpaper: String?,
    legacyGlobalWallpaper: String?
): String? {
    if (workspace != 1) return workspaceWallpaper
    return workspaceWallpaper ?: legacyGlobalWallpaper
}

internal fun infinityResolveWorkspaceSwipe(
    currentWorkspace: Int,
    horizontalDeltaPx: Float,
    verticalDeltaPx: Float,
    viewportWidthPx: Float
): Int {
    val current = infinityNormalizeWorkspace(currentWorkspace)
    if (!horizontalDeltaPx.isFinite() || !verticalDeltaPx.isFinite() ||
        !viewportWidthPx.isFinite() || viewportWidthPx <= 0f
    ) return current
    val threshold = maxOf(72f, viewportWidthPx * 0.18f)
    if (kotlin.math.abs(horizontalDeltaPx) < threshold ||
        kotlin.math.abs(horizontalDeltaPx) < kotlin.math.abs(verticalDeltaPx) * 1.25f
    ) return current
    return when {
        horizontalDeltaPx < 0f -> (current + 1).coerceAtMost(INFINITY_VIRTUAL_DESKTOP_COUNT)
        else -> (current - 1).coerceAtLeast(1)
    }
}

internal fun infinityCopyWorkspaceShortcut(
    sourcePackages: List<String>,
    targetPackages: List<String>,
    packageName: String
): List<String> {
    val normalized = packageName.trim()
    if (normalized.isBlank()) return targetPackages
    return (targetPackages + normalized).distinct()
}

internal fun infinityMoveWorkspaceShortcut(
    sourcePackages: List<String>,
    targetPackages: List<String>,
    packageName: String
): Pair<List<String>, List<String>> {
    val normalized = packageName.trim()
    if (normalized.isBlank()) return sourcePackages to targetPackages
    return sourcePackages.filterNot { it == normalized } to (targetPackages + normalized).distinct()
}

/** A saved note must not overwrite different content already owned by the destination workspace. */
internal fun infinityCanMoveWorkspaceNote(sourceNote: String?, targetNote: String?): Boolean =
    sourceNote.isNullOrBlank() || targetNote.isNullOrBlank() || sourceNote == targetNote

internal fun infinityMoveAuroraWindow(
    window: DeskWindow,
    kind: String,
    targetWorkspace: Int
): DeskWindow {
    val target = infinityNormalizeWorkspace(targetWorkspace)
    val canonicalKind = infinityCanonicalWindowKind(kind)
        ?: throw IllegalArgumentException("Window kind cannot be blank.")
    return window.copy(id = infinityWindowIdentity(canonicalKind, target), workspace = target)
}

internal fun infinityCanMoveAuroraWindow(
    windows: List<DeskWindow>,
    windowId: String,
    kind: String,
    targetWorkspace: Int
): Boolean {
    val targetId = infinitySafeWindowIdentity(kind, targetWorkspace) ?: return false
    val source = windows.firstOrNull { it.id == windowId } ?: return false
    if (source.workspace == infinityNormalizeWorkspace(targetWorkspace)) return false
    return windows.none { it.id == targetId && it.id != windowId }
}


/** Stable preference key for the last focused AURORA window in each workspace. */
internal fun infinityWorkspaceFocusedWindowKey(workspace: Int): String =
    "workspace_${infinityNormalizeWorkspace(workspace)}_focused_window_id"
