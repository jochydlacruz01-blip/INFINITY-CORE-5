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
        widthDp < 1200f -> InfinityDashboardLayoutClass.TABLET
        else -> InfinityDashboardLayoutClass.DESKTOP
    }
}

/** Compact vertical insets prevent short landscape screens losing usable dashboard area. */
internal data class InfinityDashboardVerticalInsets(val topDp: Float, val bottomDp: Float)

internal fun infinityDashboardVerticalInsets(
    layoutClass: InfinityDashboardLayoutClass,
    viewportHeightDp: Float
): InfinityDashboardVerticalInsets {
    val shortLandscape = viewportHeightDp.isFinite() && viewportHeightDp in 1f..419.99f &&
        layoutClass == InfinityDashboardLayoutClass.COMPACT_PHONE
    return when (layoutClass) {
        InfinityDashboardLayoutClass.COMPACT_PHONE -> if (shortLandscape) {
            InfinityDashboardVerticalInsets(topDp = 64f, bottomDp = 72f)
        } else {
            InfinityDashboardVerticalInsets(topDp = 88f, bottomDp = 104f)
        }
        InfinityDashboardLayoutClass.TABLET -> InfinityDashboardVerticalInsets(96f, 92f)
        InfinityDashboardLayoutClass.DESKTOP -> InfinityDashboardVerticalInsets(104f, 92f)
    }
}
