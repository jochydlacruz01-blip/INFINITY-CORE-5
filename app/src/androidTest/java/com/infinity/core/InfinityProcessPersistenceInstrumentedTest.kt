package com.infinity.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Host-orchestrated process persistence acceptance. Each test phase is invoked
 * directly with "am instrument" after one install, so Android can force-stop the
 * target process between phases without Gradle reinstalling/clearing app data.
 */
@RunWith(AndroidJUnit4::class)
class InfinityProcessPersistenceInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val packageName get() = context.packageName
    private val prefs get() = context.getSharedPreferences("infinity_desktop", Context.MODE_PRIVATE)

    @Test fun seedThreeWorkspaceStateBeforeHostForceStop() {
        val shortcuts = availableShortcutFixtures()
        assertTrue("The emulator must expose at least three launchable apps", shortcuts.size >= 3)
        val windows = expectedWindowsJson()
        val committed = prefs.edit().clear()
            .putInt("active_workspace", 2)
            .putString(infinityVirtualDesktopNameKey(1), "PROCESS-WORKSPACE-1")
            .putString(infinityVirtualDesktopNameKey(2), "PROCESS-WORKSPACE-2")
            .putString(infinityVirtualDesktopNameKey(3), "PROCESS-WORKSPACE-3")
            .putString(infinityVirtualDesktopBackgroundPresetKey(1), "nebula")
            .putString(infinityVirtualDesktopBackgroundPresetKey(2), "punk")
            .putString(infinityVirtualDesktopBackgroundPresetKey(3), "aurora")
            .putString(infinityVirtualDesktopWallpaperKey(1), "content://invalid.infinity.test/wallpaper-one")
            .putString(infinityVirtualDesktopWallpaperKey(2), "content://invalid.infinity.test/wallpaper-two")
            .putString(infinityVirtualDesktopWallpaperKey(3), "content://invalid.infinity.test/wallpaper-three")
            .putString(infinityWorkspaceDesktopShortcutKey(1), infinitySerializeDesktopShortcutPackages(listOf(shortcuts[0])))
            .putString(infinityWorkspaceDesktopShortcutKey(2), infinitySerializeDesktopShortcutPackages(listOf(shortcuts[0], shortcuts[1])))
            .putString(infinityWorkspaceDesktopShortcutKey(3), infinitySerializeDesktopShortcutPackages(listOf(shortcuts[2])))
            .putFloat(infinityWorkspaceIconPositionKey(1, "files", "x"), 41f)
            .putFloat(infinityWorkspaceIconPositionKey(1, "files", "y"), 61f)
            .putFloat(infinityWorkspaceIconPositionKey(2, "files", "x"), 142f)
            .putFloat(infinityWorkspaceIconPositionKey(2, "files", "y"), 162f)
            .putFloat(infinityWorkspaceIconPositionKey(3, "files", "x"), 243f)
            .putFloat(infinityWorkspaceIconPositionKey(3, "files", "y"), 263f)
            .putString(infinityWorkspaceFocusedWindowKey(1), "notes_1")
            .putString(infinityWorkspaceFocusedWindowKey(2), "files_2")
            .putString(infinityWorkspaceFocusedWindowKey(3), "apps_3")
            .putString(INFINITY_SAVED_WINDOWS_KEY, windows)
            .commit()
        assertTrue("Seed state must be durably committed", committed)
        assertTrue("Seed AURORA snapshot must pass production validation",
            infinityIsValidWindowSnapshot(prefs.getString(INFINITY_SAVED_WINDOWS_KEY, null)))
    }

    @Test(timeout = 90_000)
    fun captureStateAfterInitialAppLaunch() {
        val device = UiDevice.getInstance(instrumentation)
        launchDesktop()
        assertDesktopUi(device)
        Thread.sleep(1000)

        val editor = prefs.edit()
            .putInt(baseline("active_workspace"), prefs.getInt("active_workspace", -1))
            .putString(baseline("saved_windows"), prefs.getString(INFINITY_SAVED_WINDOWS_KEY, null))
        (1..3).forEach { workspace ->
            editor.putString(baseline("name:$workspace"), prefs.getString(infinityVirtualDesktopNameKey(workspace), null))
            editor.putString(baseline("preset:$workspace"), prefs.getString(infinityVirtualDesktopBackgroundPresetKey(workspace), null))
            editor.putString(baseline("wallpaper:$workspace"), prefs.getString(infinityVirtualDesktopWallpaperKey(workspace), null))
            editor.putString(baseline("shortcuts:$workspace"), prefs.getString(infinityWorkspaceDesktopShortcutKey(workspace), null))
            editor.putString(baseline("focus:$workspace"), prefs.getString(infinityWorkspaceFocusedWindowKey(workspace), null))
            editor.putFloat(baseline("icon-x:$workspace"), prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "x"), Float.NaN))
            editor.putFloat(baseline("icon-y:$workspace"), prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "y"), Float.NaN))
            val uri = prefs.getString(infinityVirtualDesktopWallpaperKey(workspace), null)
            editor.putBoolean(
                baseline("wallpaper-grant:$workspace"),
                uri != null && infinityHasPersistedWallpaperReadPermission(context, Uri.parse(uri))
            )
        }
        assertTrue("Post-launch baseline must be durably saved in app preferences", editor.commit())
    }

    @Test(timeout = 90_000)
    fun verifyStateAfterHostPerformedProcessRestart() {
        val device = UiDevice.getInstance(instrumentation)
        launchDesktop()
        assertDesktopUi(device)

        assertEquals(prefs.getInt(baseline("active_workspace"), -1), prefs.getInt("active_workspace", -2))
        val expectedWindows = JSONArray(prefs.getString(baseline("saved_windows"), "[]"))
        val actualWindows = JSONArray(prefs.getString(INFINITY_SAVED_WINDOWS_KEY, "[]"))
        assertEquals("AURORA window count after process restart", expectedWindows.length(), actualWindows.length())
        for (index in 0 until expectedWindows.length()) {
            val expected = expectedWindows.getJSONObject(index)
            val actual = actualWindows.getJSONObject(index)
            assertEquals(expected.getString("id"), actual.getString("id"))
            assertEquals(expected.getString("title"), actual.getString("title"))
            assertEquals(expected.getString("kind"), actual.getString("kind"))
            assertEquals(expected.getInt("workspace"), actual.getInt("workspace"))
            assertEquals(expected.getDouble("x"), actual.getDouble("x"), 0.01)
            assertEquals(expected.getDouble("y"), actual.getDouble("y"), 0.01)
            assertEquals(expected.getDouble("width"), actual.getDouble("width"), 0.01)
            assertEquals(expected.getDouble("height"), actual.getDouble("height"), 0.01)
            assertEquals(expected.getBoolean("minimized"), actual.getBoolean("minimized"))
            assertEquals(expected.getBoolean("maximized"), actual.getBoolean("maximized"))
        }

        (1..3).forEach { workspace ->
            assertEquals("Workspace $workspace name",
                prefs.getString(baseline("name:$workspace"), null),
                prefs.getString(infinityVirtualDesktopNameKey(workspace), null))
            assertEquals("Workspace $workspace background preset",
                prefs.getString(baseline("preset:$workspace"), null),
                prefs.getString(infinityVirtualDesktopBackgroundPresetKey(workspace), null))
            assertEquals("Workspace $workspace wallpaper URI",
                prefs.getString(baseline("wallpaper:$workspace"), null),
                prefs.getString(infinityVirtualDesktopWallpaperKey(workspace), null))
            assertEquals("Workspace $workspace shortcuts",
                prefs.getString(baseline("shortcuts:$workspace"), null),
                prefs.getString(infinityWorkspaceDesktopShortcutKey(workspace), null))
            assertEquals("Workspace $workspace focused window",
                prefs.getString(baseline("focus:$workspace"), null),
                prefs.getString(infinityWorkspaceFocusedWindowKey(workspace), null))
            assertEquals("Workspace $workspace icon X",
                prefs.getFloat(baseline("icon-x:$workspace"), Float.NaN),
                prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "x"), Float.NaN), 0.001f)
            assertEquals("Workspace $workspace icon Y",
                prefs.getFloat(baseline("icon-y:$workspace"), Float.NaN),
                prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "y"), Float.NaN), 0.001f)
            val uri = prefs.getString(infinityVirtualDesktopWallpaperKey(workspace), null)
            val grant = uri != null && infinityHasPersistedWallpaperReadPermission(context, Uri.parse(uri))
            assertEquals("Workspace $workspace persisted URI grant state",
                prefs.getBoolean(baseline("wallpaper-grant:$workspace"), false), grant)
        }
        assertTrue(actualWindows.getJSONObject(0).getBoolean("minimized"))
        assertTrue(actualWindows.getJSONObject(actualWindows.length() - 1).getBoolean("maximized"))
    }

    private fun baseline(key: String) = "process_persistence_baseline_$key"

    private fun availableShortcutFixtures(): List<String> {
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return context.packageManager.queryIntentActivities(launcherIntent, 0)
            .map { it.activityInfo.packageName }
            .filter { it != packageName }
            .distinct()
            .sorted()
    }

    private fun expectedWindowsJson() = """
        [
            {"id":"notes_1","title":"Ventana proceso 1","kind":"notes","x":31,"y":91,"width":410,"height":320,"minimized":true,"workspace":1,"maximized":false},
            {"id":"files_2","title":"Ventana proceso 2","kind":"files","x":142,"y":152,"width":520,"height":420,"minimized":false,"workspace":2,"maximized":false},
            {"id":"apps_3","title":"Ventana proceso 3","kind":"apps","x":253,"y":213,"width":480,"height":380,"minimized":false,"workspace":3,"maximized":true}
        ]
    """.trimIndent()

    private fun launchDesktop() {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName)
            ?: throw AssertionError("INFINITY launcher activity is not registered")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(intent)
    }

    private fun assertDesktopUi(device: UiDevice) {
        assertTrue("INFINITY app must be visible",
            device.wait(Until.hasObject(By.pkg(packageName)), 20_000))
        assertEquals("The seeded workspace must remain active after launch", 2,
            prefs.getInt("active_workspace", -1))
        (1..3).forEach { id ->
            assertEquals("Workspace $id name must be restored into app state",
                "PROCESS-WORKSPACE-$id",
                prefs.getString(infinityVirtualDesktopNameKey(id), null))
        }
    }
}
