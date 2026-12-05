package com.infinity.core

/**
 * On phone-sized viewports the Dock can contain more actions than fit in one row.
 * Keep its primary actions reachable with horizontal scrolling instead of clipping.
 */
internal fun infinityDockRequiresHorizontalScroll(viewportWidthDp: Float): Boolean =
    !viewportWidthDp.isFinite() || viewportWidthDp < 600f

/** Conservative first-frame reservation; replaced by the measured Dock top after layout. */
internal fun infinityDockReservedHeightDp(
    viewportWidthDp: Float,
    futuristicDesktop: Boolean,
    iconPack: String,
    viewportHeightDp: Float = Float.NaN,
    fluentTaskbar: Boolean = false
): Float = when {
    viewportWidthDp.isFinite() && viewportHeightDp.isFinite() &&
        viewportWidthDp in 600f..<1100f && viewportHeightDp < 420f -> 64f
    fluentTaskbar -> 88f
    viewportWidthDp >= 600f && futuristicDesktop -> 112f
    iconPack == "windows11" -> 74f
    viewportWidthDp < 600f -> 84f
    else -> 80f
}

/** Bottom inset that places a desktop overlay entirely above the measured Dock. */
internal fun infinityStartPanelBottomPaddingDp(
    viewportHeightDp: Float,
    dockSafeBottomDp: Float
): Float {
    val viewport = viewportHeightDp.takeIf { it.isFinite() && it > 0f } ?: return 0f
    val safeBottom = dockSafeBottomDp.takeIf { it.isFinite() }
        ?: (viewport - 112f).coerceAtLeast(0f)
    return (viewport - safeBottom).coerceIn(0f, viewport)
}

/** Caps the Start panel to the space above the Dock while preserving a small top margin. */
internal fun infinityStartPanelMaxHeightDp(dockSafeBottomDp: Float): Float =
    if (dockSafeBottomDp.isFinite()) (dockSafeBottomDp - 24f).coerceAtLeast(1f) else 1f


/** Small/compact phone layouts must keep Dock scrolling even if the desktop preference is off. */
internal fun infinityDockMustScroll(viewportWidthDp: Float, viewportHeightDp: Float): Boolean {
    if (!viewportWidthDp.isFinite() || !viewportHeightDp.isFinite()) return true
    return viewportWidthDp < 600f || (viewportHeightDp < 420f && viewportWidthDp < 1100f)
}
 

/** Keeps the tablet brand badge above the Dock regardless of its configured edge. */
internal fun infinityDesktopBrandBottomPaddingDp(
    viewportHeightDp: Float,
    dockSafeBottomDp: Float,
    gapDp: Float = 16f
): Float {
    val viewport = viewportHeightDp.takeIf { it.isFinite() && it > 0f } ?: return gapDp.coerceAtLeast(0f)
    val dockTop = dockSafeBottomDp.takeIf { it.isFinite() }?.coerceIn(0f, viewport) ?: (viewport - 112f).coerceAtLeast(0f)
    val gap = gapDp.takeIf { it.isFinite() }?.coerceAtLeast(0f) ?: 16f
    return (viewport - dockTop + gap).coerceIn(gap, viewport)
}


/**
 * User preference controls unnecessary scrolling, but never hides Dock actions:
 * overflow and compact phone layouts always keep horizontal navigation available.
 */
internal fun infinityDockScrollEnabled(
    userPreference: Boolean,
    contentWidthPx: Float,
    viewportWidthPx: Float,
    viewportWidthDp: Float,
    viewportHeightDp: Float
): Boolean {
    if (userPreference) return true
    if (!contentWidthPx.isFinite() || !viewportWidthPx.isFinite()) return true
    if (contentWidthPx > viewportWidthPx) return true
    return infinityDockMustScroll(viewportWidthDp, viewportHeightDp)
}
