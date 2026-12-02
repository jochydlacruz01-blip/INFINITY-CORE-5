package com.infinity.core

import android.content.Context
import android.content.SharedPreferences
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONException

internal const val INFINITY_SAVED_WINDOWS_KEY = "saved_windows"
internal const val INFINITY_VALID_WINDOWS_BACKUP_KEY = "saved_windows_valid_backup"

internal data class InfinityWindowSnapshotRecovery(
    val json: String,
    val restoredFromBackup: Boolean,
    val preservedCorruptSnapshot: Boolean
)

/**
 * Validates and recovers the persisted desktop-window snapshot.
 *
 * A valid snapshot is promoted only after complete structural validation. Corrupt
 * primary data is retained in a bounded evidence ring and is never promoted to backup.
 */
internal fun infinityIsValidWindowSnapshot(raw: String?): Boolean {
    if (raw.isNullOrBlank()) return false
    return try {
        val windows = JSONArray(raw)
        val seenWindowIds = HashSet<String>(windows.length())
        for (index in 0 until windows.length()) {
            val item = windows.optJSONObject(index) ?: return false
            val id = item.optString("id")
            val title = item.optString("title")
            val kind = item.optString("kind")
            // Window IDs are global identities; duplicates make restore order-dependent
            // and can cause one workspace to overwrite another workspace's window.
            if (id.isBlank() || !seenWindowIds.add(id) || title.isBlank()) return false
            if (kind !in setOf("notes", "files", "apps", "browser", "settings", "about", "terminal", "media", "connect")) return false
            if (!item.has("x") || !item.has("y") || !item.has("width") || !item.has("height") ||
                !item.has("workspace") || !item.has("minimized") || !item.has("maximized")) return false
            val x = item.getInt("x")
            val y = item.getInt("y")
            val width = item.getInt("width")
            val height = item.getInt("height")
            val workspace = item.getInt("workspace")
            if (x !in -4096..8192 || y !in -4096..8192 ||
                width !in 160..8192 || height !in 120..8192 || workspace !in 1..3) return false
            if (item.get("minimized") !is Boolean || item.get("maximized") !is Boolean) return false
        }
        true
    } catch (_: JSONException) {
        false
    } catch (_: RuntimeException) {
        false
    }
}

internal fun infinityCommitWindowSnapshot(prefs: SharedPreferences, json: String): Boolean {
    if (!infinityIsValidWindowSnapshot(json)) return false
    val current = prefs.getString(INFINITY_SAVED_WINDOWS_KEY, null)
    val editor = prefs.edit()
    if (infinityIsValidWindowSnapshot(current)) {
        // Keep the last-known-good state, not the newly written state, as the backup.
        editor.putString(INFINITY_VALID_WINDOWS_BACKUP_KEY, current)
    }
    return editor.putString(INFINITY_SAVED_WINDOWS_KEY, json).commit()
}

internal fun infinityRecoverWindowSnapshot(prefs: SharedPreferences): InfinityWindowSnapshotRecovery {
    val primary = prefs.getString(INFINITY_SAVED_WINDOWS_KEY, null)
    if (infinityIsValidWindowSnapshot(primary)) {
        return InfinityWindowSnapshotRecovery(primary!!, false, false)
    }

    val backup = prefs.getString(INFINITY_VALID_WINDOWS_BACKUP_KEY, null)
    val backupValid = infinityIsValidWindowSnapshot(backup)
    val editor = prefs.edit()
    var preserved = false
    if (!primary.isNullOrBlank()) {
        preserveCorruptWindowSnapshot(editor, prefs, primary)
        preserved = true
    }
    if (backupValid) {
        editor.putString(INFINITY_SAVED_WINDOWS_KEY, backup)
        if (!editor.commit()) {
            return InfinityWindowSnapshotRecovery("[]", false, preserved)
        }
        return InfinityWindowSnapshotRecovery(backup!!, true, preserved)
    }

    if (!backup.isNullOrBlank()) {
        preserveCorruptWindowSnapshot(editor, prefs, backup)
        preserved = true
    }
    editor.putString(INFINITY_SAVED_WINDOWS_KEY, "[]")
    // An invalid backup is evidence too; do not overwrite it with an empty snapshot.
    editor.commit()
    return InfinityWindowSnapshotRecovery("[]", false, preserved)
}

private fun preserveCorruptWindowSnapshot(
    editor: SharedPreferences.Editor,
    prefs: SharedPreferences,
    corrupt: String
) {
    val keys = listOf(
        "saved_windows_recovery_backup",
        "saved_windows_recovery_backup_2",
        "saved_windows_recovery_backup_3",
        "saved_windows_recovery_backup_4",
        "saved_windows_recovery_backup_5"
    )
    val firstFree = keys.firstOrNull { prefs.getString(it, null) == null }
    if (firstFree != null) {
        editor.putString(firstFree, corrupt)
    } else {
        for (index in keys.lastIndex downTo 1) {
            val previous = prefs.getString(keys[index - 1], null)
            if (previous != null) editor.putString(keys[index], previous)
        }
        editor.putString(keys.first(), corrupt)
    }
}

internal fun infinityHasPersistedWallpaperReadPermission(context: Context, uri: Uri): Boolean {
    return try {
        context.contentResolver.persistedUriPermissions.any {
            it.uri == uri && it.isReadPermission
        }
    } catch (_: SecurityException) {
        false
    } catch (_: RuntimeException) {
        false
    }
}

internal fun infinityTakePersistableWallpaperReadPermission(context: Context, uri: Uri): Boolean {
    return try {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        infinityHasPersistedWallpaperReadPermission(context, uri)
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    } catch (_: RuntimeException) {
        false
    }
}
