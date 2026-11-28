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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * One instrumentation test seeds real app preferences, launches the desktop,
 * force-stops the target package through UiAutomation shell access, launches a
 * fresh process, and compares the restored values against deterministic input.
 * All phases run in one Gradle invocation; no reinstall can intervene.
 */
@RunWith(AndroidJUnit4::class)
class InfinityProcessPersistenceInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val packageName get() = context.packageName

    @Test(timeout = 180_000)
    fun stateSurvivesRealTargetProcessDeathInSingleSession() {
        seedThreeWorkspaceState()

        val device = UiDevice.getInstance(instrumentation)
        launchDesktop()
        assertDesktopUi(device)
        assertSeededState("after initial launch")
        val normalizedIconPositions = captureIconPositions()

        val originalPid = device.executeShellCommand("pidof $packageName").trim()
        assertTrue("The original INFINITY process must be running", originalPid.isNotEmpty())

        device.executeShellCommand("am force-stop $packageName")
        var stopped = false
        for (attempt in 0 until 40) {
            if (device.executeShellCommand("pidof $packageName").trim().isEmpty()) {
                stopped = true
                break
            }
            Thread.sleep(250)
        }
        assertTrue("ActivityManager must terminate the original INFINITY process", stopped)

        launchDesktop()
        assertDesktopUi(device)
        var relaunchedPid = ""
        for (attempt in 0 until 40) {
            relaunchedPid = device.executeShellCommand("pidof $packageName").trim()
            if (relaunchedPid.isNotEmpty()) break
            Thread.sleep(250)
        }
        assertTrue("INFINITY must relaunch after force-stop", relaunchedPid.isNotEmpty())
        assertNotEquals("A new PID proves a new application process", originalPid, relaunchedPid)

        assertSeededState("after real process restart")
        assertIconPositionsPersisted(normalizedIconPositions)
    }

    private fun seedThreeWorkspaceState() {
        val windows = expectedWindowsJson()
        val shortcuts = availableShortcutFixtures()
        assertTrue("The emulator must expose at least three launchable apps for isolated workspace fixtures",
            shortcuts.size >= 3)
        val prefs = context.getSharedPreferences("infinity_desktop", Context.MODE_PRIVATE)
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
        assertTrue("Seed snapshot must pass the production validator",
            infinityIsValidWindowSnapshot(prefs.getString(INFINITY_SAVED_WINDOWS_KEY, null)))
    }

    private fun assertSeededState(stage: String) {
        val prefs = context.getSharedPreferences("infinity_desktop", Context.MODE_PRIVATE)
        assertEquals("$stage: active workspace", 2, prefs.getInt("active_workspace", -1))

        (1..3).forEach { workspace ->
            assertEquals("$stage: workspace $workspace name",
                "PROCESS-WORKSPACE-$workspace",
                prefs.getString(infinityVirtualDesktopNameKey(workspace), null))
            assertEquals("$stage: workspace $workspace background preset",
                listOf("nebula", "punk", "aurora")[workspace - 1],
                prefs.getString(infinityVirtualDesktopBackgroundPresetKey(workspace), null))
            assertEquals("$stage: workspace $workspace wallpaper URI",
                "content://invalid.infinity.test/wallpaper-${listOf("one", "two", "three")[workspace - 1]}",
                prefs.getString(infinityVirtualDesktopWallpaperKey(workspace), null))
            assertFalse("$stage: invalid URI must not be treated as a persisted grant",
                infinityHasPersistedWallpaperReadPermission(
                    context,
                    Uri.parse(prefs.getString(infinityVirtualDesktopWallpaperKey(workspace), null) ?: "")
                ))
            val shortcuts = availableShortcutFixtures()
            val expectedShortcuts = listOf(
                infinitySerializeDesktopShortcutPackages(listOf(shortcuts[0])),
                infinitySerializeDesktopShortcutPackages(listOf(shortcuts[0], shortcuts[1])),
                infinitySerializeDesktopShortcutPackages(listOf(shortcuts[2]))
            )[workspace - 1]
            assertEquals("$stage: workspace $workspace shortcuts",
                expectedShortcuts, prefs.getString(infinityWorkspaceDesktopShortcutKey(workspace), null))
            assertEquals("$stage: workspace $workspace focused window",
                listOf("notes_1", "files_2", "apps_3")[workspace - 1],
                prefs.getString(infinityWorkspaceFocusedWindowKey(workspace), null))
            val iconX = prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "x"), Float.NaN)
            val iconY = prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "y"), Float.NaN)
            assertTrue("$stage: workspace $workspace icon X must be finite and bounded",
                iconX.isFinite() && iconX in 0f..5000f)
            assertTrue("$stage: workspace $workspace icon Y must be finite and bounded",
                iconY.isFinite() && iconY in 0f..5000f)
        }

        val expected = JSONArray(expectedWindowsJson())
        val actual = JSONArray(prefs.getString(INFINITY_SAVED_WINDOWS_KEY, "[]"))
        assertEquals("$stage: AURORA window count", expected.length(), actual.length())
        for (index in 0 until expected.length()) {
            val left = expected.getJSONObject(index)
            val right = actual.getJSONObject(index)
            assertEquals("$stage: window id at $index", left.getString("id"), right.getString("id"))
            assertEquals("$stage: window title at $index", left.getString("title"), right.getString("title"))
            assertEquals("$stage: window kind at $index", left.getString("kind"), right.getString("kind"))
            assertEquals("$stage: window workspace at $index", left.getInt("workspace"), right.getInt("workspace"))
            assertEquals("$stage: window X at $index", left.getDouble("x"), right.getDouble("x"), 0.01)
            assertEquals("$stage: window Y at $index", left.getDouble("y"), right.getDouble("y"), 0.01)
            assertEquals("$stage: window width at $index", left.getDouble("width"), right.getDouble("width"), 0.01)
            assertEquals("$stage: window height at $index", left.getDouble("height"), right.getDouble("height"), 0.01)
            assertEquals("$stage: minimized state at $index", left.getBoolean("minimized"), right.getBoolean("minimized"))
            assertEquals("$stage: maximized state at $index", left.getBoolean("maximized"), right.getBoolean("maximized"))
        }
    }

    private fun captureIconPositions(): Map<Int, Pair<Float, Float>> {
        val prefs = context.getSharedPreferences("infinity_desktop", Context.MODE_PRIVATE)
        return (1..3).associateWith { workspace ->
            prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "x"), Float.NaN) to
                prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "y"), Float.NaN)
        }
    }

    private fun assertIconPositionsPersisted(expected: Map<Int, Pair<Float, Float>>) {
        val prefs = context.getSharedPreferences("infinity_desktop", Context.MODE_PRIVATE)
        expected.forEach { (workspace, position) ->
            assertEquals("Workspace $workspace icon X must survive process death",
                position.first,
                prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "x"), Float.NaN), 0.001f)
            assertEquals("Workspace $workspace icon Y must survive process death",
                position.second,
                prefs.getFloat(infinityWorkspaceIconPositionKey(workspace, "files", "y"), Float.NaN), 0.001f)
        }
    }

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
        val prefs = context.getSharedPreferences("infinity_desktop", Context.MODE_PRIVATE)
        assertEquals("The seeded workspace must remain active after launch", 2,
            prefs.getInt("active_workspace", -1))
        (1..3).forEach { id ->
            assertEquals("Workspace $id name must be restored into app state",
                "PROCESS-WORKSPACE-$id",
                prefs.getString(infinityVirtualDesktopNameKey(id), null))
        }
    }
}
