package com.infinity.core

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

/**
 * Fits a desktop window into the current viewport without changing its aspect ratio.
 * This is used when restoring a saved desktop layout after a rotation or form-factor change.
 */
internal fun infinityFitWindowSize(
    windowSize: Size,
    viewportSize: Size,
    minimumWidth: Float = 160f,
    minimumHeight: Float = 120f
): Size {
    val vw = viewportSize.width.takeIf { it.isFinite() && it > 0f } ?: 0f
    val vh = viewportSize.height.takeIf { it.isFinite() && it > 0f } ?: 0f
    if (vw == 0f || vh == 0f) return Size.Zero

    val rawW = windowSize.width.takeIf { it.isFinite() && it > 0f } ?: minimumWidth
    val rawH = windowSize.height.takeIf { it.isFinite() && it > 0f } ?: minimumHeight
    val minW = minimumWidth.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(vw) ?: 1f
    val minH = minimumHeight.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(vh) ?: 1f
    val scale = minOf(1f, vw / rawW, vh / rawH)
    val width = (rawW * scale).coerceIn(minW, vw)
    val height = (rawH * scale).coerceIn(minH, vh)
    return Size(width, height)
}

/** Keeps a desktop window's top-left position reachable within the usable viewport. */
internal fun infinityClampWindowPosition(
    position: Offset,
    windowSize: Size,
    viewportSize: Size,
    minimumVisible: Float = 48f
): Offset {
    val vw = viewportSize.width.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val vh = viewportSize.height.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val ww = windowSize.width.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val wh = windowSize.height.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val visible = minimumVisible.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val maxX = (vw - minOf(ww, vw) + visible).coerceAtLeast(0f)
    val maxY = (vh - minOf(wh, vh) + visible).coerceAtLeast(0f)
    val x = position.x.takeIf { it.isFinite() } ?: 0f
    val y = position.y.takeIf { it.isFinite() } ?: 0f
    return Offset(x.coerceIn(0f, maxX), y.coerceIn(0f, maxY))
}
