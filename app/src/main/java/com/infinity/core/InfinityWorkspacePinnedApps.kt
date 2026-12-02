package com.infinity.core

/**
 * Android application shortcuts belong to a desktop workspace, while the
 * PackageManager application catalogue remains shared by the whole device.
 */
internal fun infinityWorkspacePinnedAppsPreferenceKey(workspace: Int): String =
    "desktop_android_apps_workspace_${infinityNormalizeWorkspace(workspace)}"

/** The old global key is read only as a one-time migration source for Principal. */
internal fun infinityLegacyPinnedAppsPreferenceKey(workspace: Int): String? =
    if (infinityNormalizeWorkspace(workspace) == 1) "desktop_android_apps" else null

internal fun infinityPinnedAndroidAppId(packageName: String): String =
    "android_" + packageName.replace(Regex("[^A-Za-z0-9_]"), "_")
