package com.infinity.core

/**
 * Resolves a laptop-style left/right edge snap when a user finishes dragging a window.
 * Returns null for a centered window or invalid viewport; callers keep the current geometry.
 */
internal fun infinityResolveWindowEdgeSnap(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    safeBottom: Float = viewportHeight,
    safeTop: Float = 0f,
    edgeThreshold: Float = 42f
): InfinityWindowBounds? {
    val values = listOf(x, y, width, height, viewportWidth, viewportHeight, safeBottom, safeTop, edgeThreshold)
    if (values.any { !it.isFinite() } || width <= 0f || height <= 0f ||
        viewportWidth <= 0f || viewportHeight <= 0f || edgeThreshold < 0f
    ) return null

    val rightEdge = x + width
    val snapRight = when {
        x <= edgeThreshold -> false
        rightEdge >= viewportWidth - edgeThreshold -> true
        else -> return null
    }
    val safeTopValue = safeTop.coerceIn(0f, viewportHeight)
    val safeBottomValue = safeBottom.coerceIn(safeTopValue, viewportHeight)
    val halfWidth = viewportWidth / 2f
    val availableHeight = (safeBottomValue - safeTopValue).coerceAtLeast(1f)
    return infinityNormalizeWindowBounds(
        x = if (snapRight) halfWidth else 0f,
        y = safeTopValue,
        width = halfWidth,
        height = availableHeight,
        viewportWidth = viewportWidth,
        viewportHeight = viewportHeight,
        minWidth = minOf(240f, halfWidth),
        minHeight = minOf(180f, availableHeight),
        margin = 0f,
        safeBottom = safeBottomValue,
        safeTop = safeTopValue
    )
}
