package com.infinity.core

/** Width classes for the responsive INFINITY home dashboard. */
internal enum class InfinityDashboardLayoutClass {
    COMPACT_PHONE,
    TABLET,
    DESKTOP
}

/** Deterministic breakpoints shared by the dashboard UI and its unit tests. */
internal fun infinityDashboardLayoutClass(
    widthDp: Float,
    heightDp: Float = Float.POSITIVE_INFINITY
): InfinityDashboardLayoutClass {
    if (!widthDp.isFinite() || widthDp <= 0f) return InfinityDashboardLayoutClass.COMPACT_PHONE
    if (heightDp.isFinite() && heightDp > 0f && heightDp < 420f && widthDp < 1100f) {
        return InfinityDashboardLayoutClass.COMPACT_PHONE
    }
    return when {
        widthDp < 600f -> InfinityDashboardLayoutClass.COMPACT_PHONE
        widthDp < 900f -> InfinityDashboardLayoutClass.TABLET
        else -> InfinityDashboardLayoutClass.DESKTOP
    }
}
