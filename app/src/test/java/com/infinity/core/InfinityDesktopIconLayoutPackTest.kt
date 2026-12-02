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

        assertEquals(24f, tablet.horizontalGapPx, 0.001f)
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

    @Test
    fun liveIconLayoutConsumesPhoneTabletAndDesktopBreakpoints() {
        val phone = infinityDesktopIconLayoutMetrics(360f, 740f, 8)
        val tablet = infinityDesktopIconLayoutMetrics(962f, 601f, 8)
        val desktop = infinityDesktopIconLayoutMetrics(1440f, 900f, 8)

        assertEquals(8f, phone.horizontalGapPx, 0.001f)
        assertEquals(88f, phone.itemWidthPx, 0.001f)
        assertEquals(48f, phone.iconSizePx, 0.001f)

        assertEquals(12f, tablet.horizontalGapPx, 0.001f)
        assertEquals(116f, tablet.itemWidthPx, 0.001f)
        assertEquals(62f, tablet.iconSizePx, 0.001f)

        assertEquals(18f, desktop.horizontalGapPx, 0.001f)
        assertEquals(132f, desktop.itemWidthPx, 0.001f)
        assertEquals(72f, desktop.iconSizePx, 0.001f)
    }


    @Test
    fun hidingBottomDockReclaimsDesktopIconArea() {
        val dockVisible = infinityDesktopIconLayoutMetrics(
            962f, 900f, 8, density = 1f, dockAtBottom = true, dockVisible = true
        )
        val dockHidden = infinityDesktopIconLayoutMetrics(
            962f, 900f, 8, density = 1f, dockAtBottom = true, dockVisible = false
        )

        assertTrue(dockHidden.safeDesktopHeightPx > dockVisible.safeDesktopHeightPx)
        assertTrue(dockHidden.itemHeightPx >= dockVisible.itemHeightPx)
        assertTrue(dockHidden.safeDesktopHeightPx <= 900f)
    }

    @Test
    fun tabletClassificationUsesFullViewportBeforeDockReservation() {
        // 1280x800 physical pixels at 1.5 density is about 853x533 dp.
        // Dock-safe height is shorter, but the device is still a tablet.
        val tablet = infinityDesktopIconLayoutMetrics(1280f, 800f, 8, density = 1.5f)
        // Tablet policy is 12dp; the returned gap is expressed in physical pixels.
        assertEquals(18f, tablet.horizontalGapPx, 0.001f)
        assertEquals(174f, tablet.itemWidthPx, 0.001f)
    }

}
