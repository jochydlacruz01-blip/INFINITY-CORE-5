package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityVirtualDesktopRulesTest {
    @Test fun exactlyThreeStableDesktopIdentitiesAreSupported() {
        assertEquals(3, INFINITY_VIRTUAL_DESKTOP_COUNT)
        assertEquals("PRINCIPAL", infinityDefaultVirtualDesktopName(1))
        assertEquals("TRABAJO", infinityDefaultVirtualDesktopName(2))
        assertEquals("PERSONAL", infinityDefaultVirtualDesktopName(3))
    }

    @Test fun workspaceNamesAreNormalizedAndBounded() {
        assertEquals("MI ESCRITORIO", infinityNormalizeVirtualDesktopName("  MI   ESCRITORIO ", 2))
        assertEquals("TRABAJO", infinityNormalizeVirtualDesktopName("   ", 2))
        assertEquals(24, infinityNormalizeVirtualDesktopName("x".repeat(40), 1).length)
    }

    @Test fun displayNamesUseCustomProfileAndFallBackToWorkspaceIdentity() {
        assertEquals("PRINCIPAL", infinityVirtualDesktopDisplayName(null, 1))
        assertEquals("TRABAJO", infinityVirtualDesktopDisplayName("   ", 2))
        assertEquals("PERSONAL", infinityVirtualDesktopDisplayName("PERSONAL", 3))
        assertEquals("MI ESCRITORIO", infinityVirtualDesktopDisplayName("  MI   ESCRITORIO ", 2))
        assertEquals(24, infinityVirtualDesktopDisplayName("x".repeat(40), 1).length)
    }

    @Test fun preferenceKeysAreIndependentAndStable() {
        assertEquals("workspace_1_name", infinityVirtualDesktopNameKey(1))
        assertEquals("workspace_2_wallpaper_uri", infinityVirtualDesktopWallpaperKey(2))
        assertEquals("workspace_3_background_preset", infinityVirtualDesktopBackgroundPresetKey(3))
        assertEquals("workspace_1_theme_choice", infinityVirtualDesktopThemeKey(1))
        assertEquals("workspace_2_icon_pack", infinityVirtualDesktopIconPackKey(2))
        assertEquals("workspace_3_appearance", infinityVirtualDesktopAppearanceKey(3))
        assertNotEquals(infinityVirtualDesktopWallpaperKey(1), infinityVirtualDesktopWallpaperKey(2))
        assertNotEquals(infinityVirtualDesktopThemeKey(1), infinityVirtualDesktopThemeKey(2))
    }

    @Test fun eachWorkspaceHasItsOwnDistinctVisualDefaults() {
        assertEquals("midnight", infinityVirtualDesktopDefaultTheme(1))
        assertEquals("ocean", infinityVirtualDesktopDefaultTheme(2))
        assertEquals("violet", infinityVirtualDesktopDefaultTheme(3))
        assertEquals("interstellar", infinityVirtualDesktopDefaultBackground(1))
        assertEquals("aurora", infinityVirtualDesktopDefaultBackground(2))
        assertEquals("punk", infinityVirtualDesktopDefaultBackground(3))
        assertEquals("infinity", infinityVirtualDesktopDefaultIconPack(1))
        assertEquals("windows11", infinityVirtualDesktopDefaultIconPack(2))
        assertEquals("aurora", infinityVirtualDesktopDefaultIconPack(3))
    }

    @Test fun eachWorkspaceHasAPurposeBuiltNativeToolset() {
        val command = infinityVirtualDesktopExperience(1)
        val work = infinityVirtualDesktopExperience(2)
        val personal = infinityVirtualDesktopExperience(3)

        assertEquals("COMMAND CENTER", command.title)
        assertEquals("WORKSTATION", work.title)
        assertEquals("PERSONAL HUB", personal.title)
        assertTrue(command.purpose.isNotBlank())
        assertTrue(work.purpose.isNotBlank())
        assertTrue(personal.purpose.isNotBlank())

        assertEquals(listOf("files", "apps", "settings", "connect"), command.tools.map { it.id })
        assertEquals(listOf("notes", "files", "apps", "connect"), work.tools.map { it.id })
        assertEquals(listOf("apps", "notes", "files", "settings"), personal.tools.map { it.id })
        assertEquals(3, listOf(command, work, personal).map { it.title }.distinct().size)
        assertEquals(3, listOf(command, work, personal).map { it.eyebrow }.distinct().size)
        assertEquals(3, listOf(command, work, personal).map { it.purpose }.distinct().size)
        assertTrue((command.tools + work.tools + personal.tools).all { it.id in setOf("files", "notes", "apps", "settings", "connect") })
    }

    @Test fun invalidWorkspaceUsesPersonalExperienceSafely() {
        assertEquals(infinityVirtualDesktopExperience(3), infinityVirtualDesktopExperience(99))
        assertEquals(infinityVirtualDesktopExperience(1), infinityVirtualDesktopExperience(0))
    }

    @Test fun allThreeWorkspacesUseDifferentIconPacksAndNormalizeSafely() {
        assertEquals(listOf("infinity", "windows11", "aurora"), (1..3).map(::infinityVirtualDesktopDefaultIconPack))
        assertEquals("infinity", infinityNormalizeDesktopTheme(" AURORA "))
        assertEquals("windows11", infinityNormalizeDesktopTheme(" WINDOWS11 "))
        assertEquals("infinity", infinityNormalizeDesktopTheme("unsupported"))
    }

    @Test fun legacyVisualPreferencesMigrateOnlyIntoPrimaryWorkspace() {
        assertEquals("legacy-theme", infinityResolveWorkspacePreference(1, null, "legacy-theme", "midnight"))
        assertEquals("saved-theme", infinityResolveWorkspacePreference(1, "saved-theme", "legacy-theme", "midnight"))
        assertEquals("ocean", infinityResolveWorkspacePreference(2, null, "legacy-theme", "ocean"))
        assertEquals("violet", infinityResolveWorkspacePreference(3, null, "legacy-theme", "violet"))
        assertEquals("midnight", infinityResolveWorkspacePreference(1, null, null, "midnight"))
        assertEquals("midnight", infinityResolveWorkspacePreference(0, null, "legacy-theme", "midnight"))
        assertEquals("midnight", infinityResolveWorkspacePreference(4, null, "legacy-theme", "midnight"))
    }

    @Test fun legacyWallpaperMigratesOnlyIntoWorkspaceOne() {
        assertEquals("content://legacy", infinityResolveLegacyWorkspaceOneWallpaper(1, null, "content://legacy"))
        assertEquals("content://new", infinityResolveLegacyWorkspaceOneWallpaper(1, "content://new", "content://legacy"))
        assertEquals(null, infinityResolveLegacyWorkspaceOneWallpaper(2, null, "content://legacy"))
        assertEquals("content://space3", infinityResolveLegacyWorkspaceOneWallpaper(3, "content://space3", "content://legacy"))
        assertEquals(null, infinityResolveLegacyWorkspaceOneWallpaper(0, null, "content://legacy"))
        assertEquals("content://space4", infinityResolveLegacyWorkspaceOneWallpaper(4, "content://space4", "content://legacy"))
    }

    @Test fun horizontalSwipeChangesOneWorkspaceAndClampsAtEnds() {
        assertEquals(2, infinityResolveWorkspaceSwipe(1, -220f, 12f, 1000f))
        assertEquals(1, infinityResolveWorkspaceSwipe(2, 220f, 12f, 1000f))
        assertEquals(3, infinityResolveWorkspaceSwipe(3, -400f, 0f, 1000f))
        assertEquals(1, infinityResolveWorkspaceSwipe(1, 400f, 0f, 1000f))
    }

    @Test fun swipeRejectsShortVerticalAndInvalidGestures() {
        assertEquals(2, infinityResolveWorkspaceSwipe(2, -40f, 0f, 1000f))
        assertEquals(2, infinityResolveWorkspaceSwipe(2, -200f, 220f, 1000f))
        assertEquals(2, infinityResolveWorkspaceSwipe(2, Float.NaN, 0f, 1000f))
        assertEquals(2, infinityResolveWorkspaceSwipe(2, -200f, 0f, Float.NaN))
    }

    @Test fun copyingShortcutDoesNotRemoveItFromSourceAndAvoidsDuplicates() {
        val source = listOf("com.example.mail")
        val target = infinityCopyWorkspaceShortcut(source, listOf("com.example.maps"), "com.example.mail")
        assertEquals(listOf("com.example.mail"), source)
        assertEquals(listOf("com.example.maps", "com.example.mail"), target)
        assertEquals(target, infinityCopyWorkspaceShortcut(source, target, "com.example.mail"))
    }

    @Test fun movingShortcutRemovesOnlyShortcutFromSource() {
        val (source, target) = infinityMoveWorkspaceShortcut(
            listOf("com.example.mail", "com.example.notes"),
            listOf("com.example.maps"),
            "com.example.mail"
        )
        assertEquals(listOf("com.example.notes"), source)
        assertEquals(listOf("com.example.maps", "com.example.mail"), target)
    }

    @Test fun blankShortcutPackageIsIgnored() {
        assertEquals(emptyList<String>(), infinityCopyWorkspaceShortcut(emptyList(), emptyList(), " "))
        assertEquals(Pair(listOf("a"), listOf("b")), infinityMoveWorkspaceShortcut(listOf("a"), listOf("b"), " "))
    }

    @Test fun workspaceNoteMoveNeverOverwritesDifferentDestinationContent() {
        assertEquals(true, infinityCanMoveWorkspaceNote("source note", null))
        assertEquals(true, infinityCanMoveWorkspaceNote("source note", ""))
        assertEquals(true, infinityCanMoveWorkspaceNote(null, "destination note"))
        assertEquals(true, infinityCanMoveWorkspaceNote("same note", "same note"))
        assertEquals(false, infinityCanMoveWorkspaceNote("source note", "destination note"))
    }

    @Test fun movingWindowRekeysItAndPreservesCompleteWindowState() {
        val original = DeskWindow(
            id = "notes_1", title = "Notes", kind = "notes", x = 42f, y = 80f,
            width = 500f, height = 400f, minimized = true, workspace = 1, maximized = true
        )
        val moved = infinityMoveAuroraWindow(original, "notes", 3)
        assertEquals("notes_3", moved.id)
        assertEquals(3, moved.workspace)
        assertEquals(42f, moved.x)
        assertEquals(80f, moved.y)
        assertEquals(500f, moved.width)
        assertEquals(400f, moved.height)
        assertEquals(true, moved.minimized)
        assertEquals(true, moved.maximized)
        assertEquals("Notes", moved.title)
    }

    @Test fun movingWindowNormalizesTargetWorkspaceAndCanonicalKind() {
        val original = DeskWindow("notes_1", "Notes", "notes", 12f, 24f, 300f, 240f, workspace = 1)
        val moved = infinityMoveAuroraWindow(original, " NOTES ", 99)
        assertEquals("notes_3", moved.id)
        assertEquals(3, moved.workspace)
        assertEquals(original.copy(id = "notes_3", workspace = 3), moved)
    }

    @Test fun movingWindowRejectsBlankKind() {
        val original = DeskWindow("notes_1", "Notes", "notes", 12f, 24f, 300f, 240f, workspace = 1)
        assertTrue(runCatching { infinityMoveAuroraWindow(original, "   ", 2) }.isFailure)
    }

    @Test fun windowMoveRejectsMissingSourceSameWorkspaceAndDestinationCollision() {
        val first = DeskWindow("notes_1", "Notes", "notes", 0f, 0f, 300f, 200f, workspace = 1)
        val second = DeskWindow("notes_2", "Notes", "notes", 0f, 0f, 300f, 200f, workspace = 2)
        assertFalse(infinityCanMoveAuroraWindow(listOf(first), "missing", "notes", 2))
        assertFalse(infinityCanMoveAuroraWindow(listOf(first), "notes_1", "notes", 1))
        assertFalse(infinityCanMoveAuroraWindow(listOf(first, second), "notes_1", "notes", 2))
        assertTrue(infinityCanMoveAuroraWindow(listOf(first), "notes_1", "notes", 3))
    }

    @Test fun desktopIconCoordinatesUseIndependentWorkspaceKeys() {
        val firstX = infinityWorkspaceIconPositionKey(1, "files", "x")
        val secondX = infinityWorkspaceIconPositionKey(2, "files", "x")
        val thirdX = infinityWorkspaceIconPositionKey(3, "files", "x")
        assertEquals("workspace_1_files_x", firstX)
        assertEquals("workspace_2_files_x", secondX)
        assertEquals("workspace_3_files_x", thirdX)
        assertNotEquals(firstX, secondX)
        assertNotEquals(secondX, thirdX)
        assertNotEquals(
            infinityWorkspaceIconPositionKey(1, "files", "x"),
            infinityWorkspaceIconPositionKey(1, "files", "y")
        )
    }

    @Test fun desktopIconCoordinateKeysNormalizeWorkspaceAndItemIdentity() {
        assertEquals(
            infinityWorkspaceIconPositionKey(1, " Files ", "x"),
            infinityWorkspaceIconPositionKey(0, "files", "x")
        )
        assertEquals(
            infinityWorkspaceIconPositionKey(3, "FILES!", "y"),
            infinityWorkspaceIconPositionKey(9, "files", "y")
        )
        assertEquals("workspace_2_my-app_y", infinityWorkspaceIconPositionKey(2, " My-App ", "y"))
    }

    @Test fun desktopIconCoordinateKeysRejectInvalidIdentityAndAxis() {
        assertTrue(runCatching { infinityWorkspaceIconPositionKey(1, " !!! ", "x") }.isFailure)
        assertTrue(runCatching { infinityWorkspaceIconPositionKey(1, "files", "z") }.isFailure)
    }

}
