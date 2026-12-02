package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityDesktopIconLayoutPackTest {
    @Test
    fun compactViewportKeepsIconTilesInsideMeasuredWidth() {
        val layout = infinityDesktopIconLayoutMetrics(360f, 740f, 8)

        assertTrue(layout.itemWidthPx > 0f)
        assertTrue(layout.itemWidthPx <= 108f)
        assertTrue(layout.iconSizePx in 24f..62f)
        assertTrue(layout.safeDesktopHeightPx > 0f)
    }

    @Test
    fun increasingShortcutCountReducesTileHeightInsteadOfOverflowingDockArea() {
        val few = infinityDesktopIconLayoutMetrics(800f, 900f, 3)
        val many = infinityDesktopIconLayoutMetrics(800f, 900f, 12)

        assertTrue(many.itemHeightPx <= few.itemHeightPx)
        assertTrue(many.safeDesktopHeightPx <= 900f)
    }

    @Test
    fun tabletAndDesktopLayoutsRespectDensityAndDockPlacement() {
        val tablet = infinityDesktopIconLayoutMetrics(1600f, 1200f, 8, density = 2f)
        val desktop = infinityDesktopIconLayoutMetrics(2560f, 1440f, 8, density = 1f)
        val topDock = infinityDesktopIconLayoutMetrics(1600f, 1200f, 8, density = 2f, dockAtBottom = false)

        assertEquals(2f, tablet.horizontalGapPx / 24f, 0.001f)
        assertTrue(tablet.safeDesktopHeightPx < topDock.safeDesktopHeightPx)
        assertTrue(desktop.itemWidthPx > 0f)
        assertTrue(desktop.itemHeightPx > 0f)
    }

    @Test
    fun invalidDimensionsStillProduceFinitePositiveTileMetrics() {
        val layout = infinityDesktopIconLayoutMetrics(
            Float.NaN, Float.POSITIVE_INFINITY, -5,
            density = Float.NaN
        )

        listOf(
            layout.safeDesktopHeightPx, layout.itemWidthPx, layout.itemHeightPx,
            layout.horizontalGapPx, layout.verticalGapPx, layout.topInsetPx, layout.iconSizePx
        ).forEach { assertTrue(it.isFinite() && it > 0f) }
    }
}
