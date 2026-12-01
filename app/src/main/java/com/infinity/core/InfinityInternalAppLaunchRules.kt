package com.infinity.core

import android.content.pm.PackageManager
import java.net.URI
import java.security.MessageDigest
import java.util.Locale

internal const val INFINITY_INTERNAL_APP_WEB_URL_METADATA = "com.infinity.core.INTERNAL_WEB_URL"

internal enum class InfinityAppLaunchMode {
    INTERNAL,
    EXTERNAL
}

internal fun infinityIsValidAndroidPackageName(packageName: String): Boolean =
    packageName.length in 3..255 &&
        packageName.matches(Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+"))

/** Opaque, stable AURORA window kind for one compatible Android package. */
internal fun infinityInternalAppWindowKind(packageName: String): String {
    require(infinityIsValidAndroidPackageName(packageName)) { "Android package name is invalid." }
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(packageName.toByteArray(Charsets.UTF_8))
    return "app_" + digest.take(12).joinToString("") { "%02x".format(it) }
}

internal fun infinityIsInternalAppWindowKind(kind: String?): Boolean =
    kind?.matches(Regex("app_[a-f0-9]{24}")) == true

/** The package name is never exposed in preference keys. */
internal fun infinityAppLaunchModePreferenceKey(packageName: String): String {
    require(infinityIsValidAndroidPackageName(packageName)) { "Android package name is invalid." }
    val digest = MessageDigest.getInstance("SHA-256")
        .digest(packageName.toByteArray(Charsets.UTF_8))
    return "app_launch_mode_" + digest.take(12).joinToString("") { "%02x".format(it) }
}

/** Compatible web-surface apps default to internal; unsupported native apps always remain external. */
internal fun infinityResolveAppLaunchMode(
    savedPreference: String?,
    hasCompatibleInternalSurface: Boolean
): InfinityAppLaunchMode {
    if (!hasCompatibleInternalSurface) return InfinityAppLaunchMode.EXTERNAL
    return when (savedPreference?.trim()?.lowercase(Locale.ROOT)) {
        "external" -> InfinityAppLaunchMode.EXTERNAL
        else -> InfinityAppLaunchMode.INTERNAL
    }
}

/** Only HTTPS DNS origins are eligible for an internal WebView surface. */
internal fun infinityValidateInternalAppWebUrl(rawUrl: String?): String? {
    val value = rawUrl?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2048 } ?: return null
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase(Locale.ROOT)
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    if (!uri.isAbsolute || scheme != "https" || uri.rawUserInfo != null ||
        (uri.port != -1 && uri.port !in 1..65535) ||
        host == "localhost" || host.endsWith(".local") ||
        host.matches(Regex("[0-9.]+")) || ':' in host
    ) return null
    if (host.length > 253 || host.split('.').any { label ->
            label.isEmpty() || label.length > 63 || label.first() == '-' || label.last() == '-' ||
                label.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' }
        }) return null
    return runCatching { uri.toASCIIString() }.getOrNull()
}

/** Reads the opt-in compatibility contract from the installed app's signed manifest. */
internal fun infinityResolveInternalAppWebUrl(
    packageManager: PackageManager,
    packageName: String
): String? {
    if (!infinityIsValidAndroidPackageName(packageName)) return null
    return runCatching {
        val info = packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA)
        infinityValidateInternalAppWebUrl(
            info.metaData?.getString(INFINITY_INTERNAL_APP_WEB_URL_METADATA)
        )
    }.getOrNull()
}
