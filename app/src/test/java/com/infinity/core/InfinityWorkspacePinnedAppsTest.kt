package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InfinityWorkspacePinnedAppsTest {
    @Test
    fun eachWorkspaceHasItsOwnPinnedAppsPreferenceKey() {
        val principal = infinityWorkspacePinnedAppsPreferenceKey(1)
        val work = infinityWorkspacePinnedAppsPreferenceKey(2)
        val personal = infinityWorkspacePinnedAppsPreferenceKey(3)

        assertNotEquals(principal, work)
        assertNotEquals(principal, personal)
        assertNotEquals(work, personal)
        assertEquals("desktop_android_apps_workspace_1", principal)
        assertEquals("desktop_android_apps_workspace_2", work)
        assertEquals("desktop_android_apps_workspace_3", personal)
    }

    @Test
    fun legacyGlobalPinsCanOnlyMigrateIntoPrincipal() {
        assertEquals("desktop_android_apps", infinityLegacyPinnedAppsPreferenceKey(1))
        assertNull(infinityLegacyPinnedAppsPreferenceKey(2))
        assertNull(infinityLegacyPinnedAppsPreferenceKey(3))
    }

    @Test
    fun packageShortcutIdentityIsStableAcrossWorkspaces() {
        assertEquals(
            infinityPinnedAndroidAppId("com.example.editor"),
            infinityPinnedAndroidAppId("com.example.editor")
        )
    }
}
