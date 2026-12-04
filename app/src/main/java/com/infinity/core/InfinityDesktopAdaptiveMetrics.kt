package com.infinity.core

/**
 * Display metrics for the desktop shell. Compact phones use a denser icon grid
 * and reserve less space for the header and dock; tablet geometry stays unchanged.
 */
internal data class InfinityDesktopAdaptiveMetrics(
    val isCompactPhone: Boolean,
    val isLargeDesktop: Boolean,
    val itemWidthDp: Float,
    val itemHeightDp: Float,
    val leftInsetDp: Float,
    val topInsetDp: Float,
    val rightInsetDp: Float,
    val bottomInsetDp: Float,
    val horizontalGapDp: Float,
    val verticalGapDp: Float,
    val tileWidthDp: Float,
    val tilePaddingDp: Float,
    val badgeSizeDp: Float
)

internal fun infinityDesktopAdaptiveMetrics(
    viewportWidthDp: Float,
    viewportHeightDp: Float
): InfinityDesktopAdaptiveMetrics {
    val hasValidViewport = viewportWidthDp.isFinite() && viewportHeightDp.isFinite() &&
        viewportWidthDp >= 1f && viewportHeightDp >= 1f
    // A phone in landscape can be wider than 600dp; use its short height as
    // an additional signal so the desktop shell does not switch to tablet sizing.
    val compactPhone = hasValidViewport && (
        viewportWidthDp < 600f || (viewportHeightDp < 420f && viewportWidthDp < 1100f)
    )
    val largeDesktop = hasValidViewport && viewportWidthDp >= 1200f
    // Wide split-screen windows can still be very short. Preserve their
    // desktop/tablet grid width, but reclaim vertical room for the header and Dock.
    val shortWideViewport = hasValidViewport && viewportWidthDp >= 1100f &&
        viewportHeightDp < 420f
    return if (compactPhone) {
        // Short landscape viewports need to reclaim vertical space from the
        // header and dock so the desktop grid remains usable without scrolling.
        val compactLandscape = viewportHeightDp < 420f
        InfinityDesktopAdaptiveMetrics(
            isCompactPhone = true,
            isLargeDesktop = false,
            itemWidthDp = 88f,
            itemHeightDp = if (compactLandscape) 96f else 108f,
            leftInsetDp = 12f,
            topInsetDp = if (compactLandscape) 76f else 100f,
            rightInsetDp = 12f,
            bottomInsetDp = if (compactLandscape) 76f else 104f,
            horizontalGapDp = 8f,
            verticalGapDp = 8f,
            tileWidthDp = 88f,
            tilePaddingDp = 4f,
            badgeSizeDp = 48f
        )
    } else if (largeDesktop) {
        InfinityDesktopAdaptiveMetrics(
            isCompactPhone = false,
            isLargeDesktop = true,
            itemWidthDp = 132f,
            itemHeightDp = 166f,
            leftInsetDp = 24f,
            topInsetDp = if (shortWideViewport) 76f else 132f,
            rightInsetDp = 24f,
            bottomInsetDp = if (shortWideViewport) 88f else 184f,
            horizontalGapDp = 18f,
            verticalGapDp = 18f,
            tileWidthDp = 124f,
            tilePaddingDp = 10f,
            badgeSizeDp = 72f
        )
    } else {
        InfinityDesktopAdaptiveMetrics(
            isCompactPhone = false,
            isLargeDesktop = false,
            itemWidthDp = 116f,
            itemHeightDp = 150f,
            leftInsetDp = 16f,
            topInsetDp = if (shortWideViewport) 76f else 118f,
            rightInsetDp = 16f,
            bottomInsetDp = if (shortWideViewport) 88f else 168f,
            horizontalGapDp = 12f,
            verticalGapDp = 14f,
            tileWidthDp = 108f,
            tilePaddingDp = 8f,
            badgeSizeDp = 62f
        )
    }
}
