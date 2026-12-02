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
internal const val INFINITY_MAX_PERSISTED_WINDOWS = 128
internal const val INFINITY_MAX_WINDOW_SNAPSHOT_CHARS = 256 * 1024

internal fun infinityIsValidWindowSnapshot(raw: String?): Boolean {
    if (raw.isNullOrBlank() || raw.length > INFINITY_MAX_WINDOW_SNAPSHOT_CHARS) return false
    return try {
        val windows = JSONArray(raw)
        if (windows.length() > INFINITY_MAX_PERSISTED_WINDOWS) return false
        val seenWindowIds = HashSet<String>(windows.length())
        // Keep this allowlist aligned with the window kinds that MainActivity can actually restore.\n        // Accepting an unsupported kind would mark the whole snapshot valid, then silently drop it on startup.\n        val allowedKinds = setOf("files", "notes", "apps", "connect", "settings", "about")
        for (index in 0 until windows.length()) {
            val item = windows.optJSONObject(index) ?: return false
            // Do not coerce malformed JSON values (for example numbers or objects)
            // into IDs/titles, or fractional geometry into truncated pixel values.
            val id = item.opt("id") as? String ?: return false
            val title = item.opt("title") as? String ?: return false
            val kind = item.opt("kind") as? String ?: return false
            if (id.isBlank() || id.length > 128 || id.any { it.isISOControl() } ||
                !seenWindowIds.add(id) || title.isBlank() || title.length > 80) return false
            if (kind !in allowedKinds) return false

            fun finiteNumber(name: String): Double? {
                val number = item.opt(name) as? Number ?: return null
                return number.toDouble().takeIf { it.isFinite() }
            }

            // Window geometry is persisted from Compose Float coordinates and can
            // legitimately contain fractions. Only the workspace index is integral.
            val x = finiteNumber("x") ?: return false
            val y = finiteNumber("y") ?: return false
            val width = finiteNumber("width") ?: return false
            val height = finiteNumber("height") ?: return false
            val workspaceValue = finiteNumber("workspace") ?: return false
            if (workspaceValue % 1.0 != 0.0 ||
                workspaceValue !in 1.0..3.0 ||
                x !in -4096.0..8192.0 || y !in -4096.0..8192.0 ||
                width !in 160.0..8192.0 || height !in 120.0..8192.0) return false
            if (item.opt("minimized") !is Boolean || item.opt("maximized") !is Boolean) return false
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
    val corruptEvidence = listOfNotNull(
        primary?.takeIf { !infinityIsValidWindowSnapshot(it) },
        backup?.takeIf { !infinityIsValidWindowSnapshot(it) }
    ).distinct()
    if (corruptEvidence.isNotEmpty()) {
        preserveCorruptWindowSnapshots(editor, prefs, corruptEvidence)
    }
    val preserved = corruptEvidence.isNotEmpty()

    if (backupValid) {
        editor.putString(INFINITY_SAVED_WINDOWS_KEY, backup)
        if (!editor.commit()) {
            return InfinityWindowSnapshotRecovery("[]", false, preserved)
        }
        return InfinityWindowSnapshotRecovery(backup!!, true, preserved)
    }

    editor.putString(INFINITY_SAVED_WINDOWS_KEY, "[]")
    // Invalid primary and backup remain in the bounded evidence ring.
    editor.commit()
    return InfinityWindowSnapshotRecovery("[]", false, preserved)
}

private fun preserveCorruptWindowSnapshots(
    editor: SharedPreferences.Editor,
    prefs: SharedPreferences,
    corruptSnapshots: List<String>
) {
    val keys = listOf(
        "saved_windows_recovery_backup",
        "saved_windows_recovery_backup_2",
        "saved_windows_recovery_backup_3",
        "saved_windows_recovery_backup_4",
        "saved_windows_recovery_backup_5"
    )
    // Build the complete ring in memory before writing. Reading prefs after queuing
    // editor.putString() would otherwise see stale values and let the second corrupt
    // snapshot overwrite the first one during the same recovery transaction.
    val evidence = keys.mapNotNull { prefs.getString(it, null) } + corruptSnapshots
    val retained = evidence.takeLast(keys.size)
    keys.forEachIndexed { index, key ->
        if (index < retained.size) editor.putString(key, retained[index])
        else editor.remove(key)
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
