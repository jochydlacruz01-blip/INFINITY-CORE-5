package com.infinity.core

/** Cascades new windows in a repeatable pattern and keeps them within the visible area. */
internal fun infinityInitialWindowPosition(
    index: Int,
    viewportWidth: Float,
    viewportHeight: Float,
    windowWidth: Float = 370f,
    windowHeight: Float = 330f
): Pair<Float, Float> {
    val safeViewportWidth = viewportWidth.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeViewportHeight = viewportHeight.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeWindowWidth = windowWidth.takeIf { it.isFinite() && it > 0f } ?: safeViewportWidth
    val safeWindowHeight = windowHeight.takeIf { it.isFinite() && it > 0f } ?: safeViewportHeight
    val maxX = (safeViewportWidth - safeWindowWidth).coerceAtLeast(0f)
    val maxY = (safeViewportHeight - safeWindowHeight).coerceAtLeast(0f)
    val safeIndex = index.coerceAtLeast(0)
    val step = 22f
    val cascadeCount = 12
    val offset = (safeIndex % cascadeCount) * step
    return (90f + offset).coerceIn(0f, maxX) to (75f + offset).coerceIn(0f, maxY)
}

/** Chooses a useful default window size without allowing it to exceed a phone viewport. */
internal fun infinityInitialWindowSize(
    viewportWidth: Float,
    viewportHeight: Float,
    preferredWidth: Float = 370f,
    preferredHeight: Float = 330f,
    horizontalMargin: Float = 24f,
    verticalMargin: Float = 150f
): Pair<Float, Float> {
    val safeViewportWidth = viewportWidth.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeViewportHeight = viewportHeight.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeHorizontalMargin = horizontalMargin.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val safeVerticalMargin = verticalMargin.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val availableWidth = (safeViewportWidth - safeHorizontalMargin).coerceAtLeast(1f)
    val availableHeight = (safeViewportHeight - safeVerticalMargin).coerceAtLeast(1f)
    val safePreferredWidth = preferredWidth.takeIf { it.isFinite() && it > 0f } ?: availableWidth
    val safePreferredHeight = preferredHeight.takeIf { it.isFinite() && it > 0f } ?: availableHeight
    // Preserve a usable touch target on phones while never exceeding the measured
    // viewport. On very short landscape layouts the viewport wins over the minimum.
    val resolvedWidth = safePreferredWidth.coerceAtMost(availableWidth)
    val resolvedHeight = safePreferredHeight.coerceAtMost(availableHeight)
    return resolvedWidth to resolvedHeight
}

/** Clamp a window's top-left position after movement, recovering from invalid geometry. */
internal fun infinityClampWindowPosition(
    x: Float,
    y: Float,
    windowWidth: Float,
    windowHeight: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    safeBottom: Float = viewportHeight,
    safeTop: Float = 0f
): Pair<Float, Float> {
    val safeViewportWidth = viewportWidth.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val safeViewportHeight = viewportHeight.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val safeDockBottom = safeBottom.takeIf { it.isFinite() }?.coerceIn(0f, safeViewportHeight)
        ?: safeViewportHeight
    val safeDockTop = safeTop.takeIf { it.isFinite() }?.coerceIn(0f, safeDockBottom) ?: 0f
    val safeWindowWidth = windowWidth.takeIf { it.isFinite() && it >= 0f } ?: safeViewportWidth
    val safeWindowHeight = windowHeight.takeIf { it.isFinite() && it >= 0f } ?: safeViewportHeight
    val maxX = (safeViewportWidth - safeWindowWidth).coerceAtLeast(0f)
    val maxY = (safeDockBottom - safeWindowHeight).coerceAtLeast(safeDockTop)
    val safeX = x.takeIf { it.isFinite() } ?: 0f
    val safeY = y.takeIf { it.isFinite() } ?: safeDockTop
    return safeX.coerceIn(0f, maxX) to safeY.coerceIn(safeDockTop, maxY)
}

/** Normalized geometry for a restored window, ensuring it remains reachable on a changed viewport. */
internal data class InfinityWindowBounds(val x: Float, val y: Float, val width: Float, val height: Float)

internal fun infinityNormalizeWindowBounds(
    x: Float, y: Float, width: Float, height: Float,
    viewportWidth: Float, viewportHeight: Float,
    minWidth: Float = 240f, minHeight: Float = 180f,
    margin: Float = 16f,
    safeBottom: Float = viewportHeight,
    safeTop: Float = 0f
): InfinityWindowBounds {
    val safeViewportWidth = viewportWidth.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeViewportHeight = viewportHeight.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeMargin = margin.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val safeDockBottom = safeBottom.takeIf { it.isFinite() }?.coerceIn(0f, safeViewportHeight)
        ?: safeViewportHeight
    val safeDockTop = safeTop.takeIf { it.isFinite() }?.coerceIn(0f, safeDockBottom) ?: 0f
    val availableWidth = (safeViewportWidth - safeMargin).coerceAtLeast(1f)
    val availableHeight = (safeDockBottom - safeDockTop - safeMargin).coerceAtLeast(1f)
    val safeMinWidth = minWidth.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeMinHeight = minHeight.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeRequestedWidth = width.takeIf { it.isFinite() && it > 0f } ?: safeMinWidth
    val safeRequestedHeight = height.takeIf { it.isFinite() && it > 0f } ?: safeMinHeight
    val normalizedWidth = safeRequestedWidth.coerceIn(safeMinWidth.coerceAtMost(availableWidth), availableWidth)
    val normalizedHeight = safeRequestedHeight.coerceIn(safeMinHeight.coerceAtMost(availableHeight), availableHeight)
    val (safeX, safeY) = infinityClampWindowPosition(
        x, y, normalizedWidth, normalizedHeight, safeViewportWidth, safeViewportHeight, safeDockBottom, safeDockTop
    )
    return InfinityWindowBounds(safeX, safeY, normalizedWidth, normalizedHeight)
}
/** Converts a Compose pointer delta in physical pixels to the dp unit used by window geometry. */
internal fun infinityGestureDeltaToDp(deltaPx: Float, density: Float): Float {
    val safeDelta = deltaPx.takeIf { it.isFinite() } ?: 0f
    val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    return safeDelta / safeDensity
}

/**
 * Finds the first reachable placement that does not cover an existing window.
 * Existing bounds and the returned point use viewport-local dp coordinates.
 */
internal fun infinityNonOverlappingWindowPosition(
    index: Int,
    viewportWidth: Float,
    viewportHeight: Float,
    windowWidth: Float,
    windowHeight: Float,
    occupied: List<InfinityWindowBounds>,
    gap: Float = 18f
): Pair<Float, Float> {
    val safeWidth = viewportWidth.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeHeight = viewportHeight.takeIf { it.isFinite() && it > 0f } ?: 1f
    val safeWindowWidth = windowWidth.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(safeWidth) ?: safeWidth
    val safeWindowHeight = windowHeight.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(safeHeight) ?: safeHeight
    val safeGap = gap.takeIf { it.isFinite() && it >= 0f } ?: 0f
    val maxX = (safeWidth - safeWindowWidth).coerceAtLeast(0f)
    val maxY = (safeHeight - safeWindowHeight).coerceAtLeast(0f)
    val base = infinityInitialWindowPosition(index, safeWidth, safeHeight, safeWindowWidth, safeWindowHeight)
    val stepX = (safeWindowWidth + safeGap).coerceAtLeast(1f)
    val stepY = (safeWindowHeight + safeGap).coerceAtLeast(1f)
    val columns = (maxX / stepX).toInt() + 1
    val rows = (maxY / stepY).toInt() + 1
    val candidates = buildList {
        add(base)
        for (row in 0..rows) {
            for (column in 0..columns) {
                add((column * stepX).coerceAtMost(maxX) to (row * stepY).coerceAtMost(maxY))
            }
        }
        // Grid-only candidates can miss free strips immediately beside a window.
        // Add positions aligned to occupied edges before choosing the nearest slot.
        val validBounds = occupied.filter {
            it.x.isFinite() && it.y.isFinite() &&
                it.width.isFinite() && it.height.isFinite() &&
                it.width > 0f && it.height > 0f
        }
        val xAnchors = buildSet {
            add(0f)
            add(maxX)
            add(base.first)
            validBounds.forEach { bounds ->
                add((bounds.x - safeWindowWidth - safeGap).coerceIn(0f, maxX))
                add((bounds.x + bounds.width + safeGap).coerceIn(0f, maxX))
            }
        }
        val yAnchors = buildSet {
            add(0f)
            add(maxY)
            add(base.second)
            validBounds.forEach { bounds ->
                add((bounds.y - safeWindowHeight - safeGap).coerceIn(0f, maxY))
                add((bounds.y + bounds.height + safeGap).coerceIn(0f, maxY))
            }
        }
        xAnchors.forEach { x -> yAnchors.forEach { y -> add(x to y) } }
    }.distinct()

    fun overlaps(x: Float, y: Float): Boolean = occupied.any { bounds ->
        if (!bounds.x.isFinite() || !bounds.y.isFinite() ||
            !bounds.width.isFinite() || !bounds.height.isFinite() ||
            bounds.width <= 0f || bounds.height <= 0f
        ) return@any false
        x < bounds.x + bounds.width + safeGap &&
            x + safeWindowWidth + safeGap > bounds.x &&
            y < bounds.y + bounds.height + safeGap &&
            y + safeWindowHeight + safeGap > bounds.y
    }

    // Resolve equal-distance placements deterministically: prefer the higher
    // visible slot, then the leftmost one. This keeps first-opened windows
    // aligned to the top edge when equivalent free space exists.
    return candidates.asSequence()
        .filter { (x, y) -> !overlaps(x, y) }
        .minWithOrNull(
            // Keep the new window on the same horizontal band whenever possible.
            // Only move it down when occupied windows leave no free side-by-side slot.
            compareBy<Pair<Float, Float>> { (_, y) ->
                kotlin.math.abs(y - base.second)
            }.thenBy { (x, _) ->
                kotlin.math.abs(x - base.first)
            }.thenBy { it.second }.thenBy { it.first }
        ) ?: base
}
