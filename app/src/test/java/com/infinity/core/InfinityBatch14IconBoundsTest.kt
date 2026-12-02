package com.infinity.core

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

class InfinityBatch14IconBoundsTest {
    @Test fun nonFiniteDragAndViewportValuesRecoverToFiniteCoordinates() {
        val result = infinityBoundIconOffset(Offset(Float.NaN, Float.POSITIVE_INFINITY), Offset(Float.NaN, -5f), Float.NaN, Float.NEGATIVE_INFINITY)
        assertEquals(Offset(0f, 0f), result)
    }

    @Test fun invalidItemMetricsAreSanitizedAndFinite() {
        val result = infinityBoundIconOffset(Offset(40f, 50f), Offset(10f, 10f), 200f, 300f, Float.NaN, Float.POSITIVE_INFINITY)
        assertEquals(Offset(50f, 60f), result)
    }

    @Test fun iconDragClampsToDesktopEdges() {
        assertEquals(Offset(0f, 0f), infinityBoundIconOffset(Offset(20f, 30f), Offset(-50f, -60f), 500f, 600f))
        assertEquals(Offset(390f, 450f), infinityBoundIconOffset(Offset(390f, 450f), Offset(40f, 60f), 500f, 600f))
    }

    @Test fun smallerViewportKeepsIconOriginWithinBounds() {
        assertEquals(Offset(0f, 0f), infinityBoundIconOffset(Offset(20f, 30f), Offset(5f, 5f), 80f, 100f))
    }

    @Test fun restoredIconPositionIsClampedWhenViewportShrinks() {
        assertEquals(
            Offset(390f, 450f),
            infinityBoundIconOffset(Offset(820f, 940f), Offset.Zero, 500f, 600f)
        )
    }

    @Test fun restoredIconPositionIsPreservedWhenStillVisible() {
        assertEquals(
            Offset(120f, 160f),
            infinityBoundIconOffset(Offset(120f, 160f), Offset.Zero, 500f, 600f)
        )
    }
    @Test fun iconGridStartsInColumnsAndMovesDownByRows() {
        assertEquals(Offset(12f, 24f), infinityDesktopIconGridOffset(0, 400f, 100f, 120f))
        assertEquals(Offset(124f, 24f), infinityDesktopIconGridOffset(1, 400f, 100f, 120f))
        assertEquals(Offset(236f, 24f), infinityDesktopIconGridOffset(2, 400f, 100f, 120f))
        assertEquals(Offset(12f, 158f), infinityDesktopIconGridOffset(3, 400f, 100f, 120f))
    }

    @Test fun gridIconPlacementLimitsColumnOnNarrowScreen() {
        assertEquals(Offset(0f, 158f), infinityDesktopIconGridOffset(1, 90f, 100f, 120f, horizontalGap = 12f))
    }
    @Test fun topDockLayoutReservesTopInsteadOfBottomAndKeepsUsableHeight() {
        val bottom = infinityDesktopIconLayoutMetrics(1200f, 900f, 7, density = 1f, dockAtBottom = true)
        val top = infinityDesktopIconLayoutMetrics(1200f, 900f, 7, density = 1f, dockAtBottom = false)
        assertEquals(732f, bottom.safeDesktopHeightPx, 0.001f)
        assertEquals(844f, top.safeDesktopHeightPx, 0.001f)
        // 1200dp crosses the large-desktop breakpoint, whose top inset is 132dp.
        assertEquals(132f, top.topInsetPx, 0.001f)
    }

    @Test fun iconSafeHeightUsesMeasuredBottomDockEdge() {
        assertEquals(
            644f,
            infinityDesktopSafeIconHeightPx(900f, 700f, dockVisible = true, dockAtBottom = true),
            0.001f
        )
    }

    @Test fun hiddenOrTopDockDoesNotReserveBottomDesktopSpace() {
        assertEquals(
            844f,
            infinityDesktopSafeIconHeightPx(900f, 700f, dockVisible = false, dockAtBottom = true),
            0.001f
        )
        assertEquals(
            844f,
            infinityDesktopSafeIconHeightPx(900f, 700f, dockVisible = true, dockAtBottom = false),
            0.001f
        )
    }

    @Test fun iconSafeHeightScalesMeasuredDockAndSafetyGapByDensity() {
        assertEquals(
            1288f,
            infinityDesktopSafeIconHeightPx(1800f, 700f, dockVisible = true, dockAtBottom = true, density = 2f),
            0.001f
        )
    }

    @Test fun invalidMeasuredDockBoundsRecoverToViewport() {
        assertEquals(
            844f,
            infinityDesktopSafeIconHeightPx(900f, Float.NaN, dockVisible = true, dockAtBottom = true),
            0.001f
        )
        assertEquals(
            0f,
            infinityDesktopSafeIconHeightPx(Float.NaN, 0f, dockVisible = true, dockAtBottom = true),
            0.001f
        )
    }

    @Test fun dockSafeZoneSubtractsDockInsetsAndGap() {
        assertEquals(432f, infinityDesktopHeightAboveDock(600f), 0.001f)
    }

    @Test fun dockSafeZoneNeverReturnsNegativeHeight() {
        assertEquals(0f, infinityDesktopHeightAboveDock(80f, 100f, 30f, 50f), 0.001f)
    }
    @Test fun resolverMovesOverlappingIconsIntoSeparateSlots() {
        val result = infinityResolveIconOverlaps(
            listOf(Offset(10f, 10f), Offset(10f, 10f)),
            500f, 600f
        )
        assertEquals(Offset(10f, 118f), result[0])
        assertEquals(false, result[0] == result[1])
    }

    @Test fun resolverPreservesNonOverlappingPositions() {
        val result = infinityResolveIconOverlaps(
            listOf(Offset(10f, 10f), Offset(150f, 10f)),
            500f, 600f
        )
        assertEquals(Offset(10f, 118f), result[0])
        assertEquals(Offset(150f, 118f), result[1])
    }

    @Test fun resolverSeparatesDenseIconsAcrossAvailableGridCells() {
        val result = infinityResolveIconOverlaps(List(6) { Offset(10f, 10f) }, 280f, 650f, 110f, 120f, topInset = 20f)
        assertEquals(6, result.distinct().size)
        for (i in result.indices) for (j in i + 1 until result.size) {
            val a = result[i]; val b = result[j]
            assertEquals(false, a.x < b.x + 110f && a.x + 110f > b.x && a.y < b.y + 120f && a.y + 120f > b.y)
        }
    }
    @Test fun gridPlacementRecoversFromNonFiniteAndNegativeMetrics() {
        val result = infinityDesktopIconGridOffset(
            2, Float.NaN, Float.NaN, Float.POSITIVE_INFINITY,
            horizontalGap = Float.NEGATIVE_INFINITY,
            verticalGap = Float.NaN,
            topInset = Float.NEGATIVE_INFINITY
        )
        assertEquals(true, result.x.isFinite() && result.y.isFinite())
        assertEquals(true, result.x >= 0f && result.y >= 0f)
    }

    @Test fun dockSafeZoneRecoversFromNonFiniteMetrics() {
        assertEquals(0f, infinityDesktopHeightAboveDock(Float.NaN), 0.001f)
        assertEquals(432f, infinityDesktopHeightAboveDock(600f, Float.POSITIVE_INFINITY), 0.001f)
    }

    @Test fun overlapResolverReturnsFiniteCoordinatesForInvalidMetrics() {
        val result = infinityResolveIconOverlaps(
            listOf(Offset(Float.NaN, Float.POSITIVE_INFINITY), Offset(-20f, Float.NaN)),
            Float.NaN, Float.NEGATIVE_INFINITY,
            itemWidth = Float.NaN, itemHeight = Float.POSITIVE_INFINITY,
            horizontalGap = Float.NaN, verticalGap = Float.NEGATIVE_INFINITY,
            topInset = Float.NaN
        )
        assertEquals(2, result.size)
        result.forEach { assertEquals(true, it.x.isFinite() && it.y.isFinite()) }
    }


    @Test fun liveIconLayoutConsumesCompactPhoneMetricsInPortraitAndLandscape() {
        val portrait = infinityDesktopIconLayoutMetrics(393f, 852f, 8, density = 1f)
        assertEquals(88f, portrait.itemWidthPx, 0.001f)
        assertEquals(108f, portrait.itemHeightPx, 0.001f)
        assertEquals(100f, portrait.topInsetPx, 0.001f)

        val landscape = infinityDesktopIconLayoutMetrics(844f, 390f, 8, density = 1f)
        assertEquals(88f, landscape.itemWidthPx, 0.001f)
        assertEquals(96f, landscape.itemHeightPx, 0.001f)
        assertEquals(76f, landscape.topInsetPx, 0.001f)
    }

    @Test fun liveIconLayoutUsesIntermediateTabletAndExpandedDesktopMetrics() {
        val tablet = infinityDesktopIconLayoutMetrics(962f, 601f, 8, density = 1f)
        assertEquals(118f, tablet.topInsetPx, 0.001f)
        assertEquals(116f, tablet.itemWidthPx, 0.001f)
        assertEquals(150f, tablet.itemHeightPx, 0.001f)

        val desktop = infinityDesktopIconLayoutMetrics(1440f, 900f, 10, density = 1f)
        assertEquals(132f, desktop.itemWidthPx, 0.001f)
        assertEquals(132f, desktop.topInsetPx, 0.001f)
        assertEquals(72f, desktop.iconSizePx, 0.001f)
    }

    @Test fun liveIconLayoutKeepsEveryIconInsideMeasuredDockSafeArea() {
        listOf(
            Triple(393f, 852f, 8),
            Triple(844f, 390f, 8),
            Triple(962f, 601f, 8),
            Triple(1440f, 900f, 10)
        ).forEach { (width, height, count) ->
            val metrics = infinityDesktopIconLayoutMetrics(width, height, count, density = 1f)
            assertEquals(true, metrics.itemWidthPx > 0f && metrics.itemHeightPx > 0f)
            assertEquals(true, metrics.topInsetPx + metrics.itemHeightPx <= metrics.safeDesktopHeightPx + 0.001f)
            assertEquals(true, metrics.itemWidthPx <= width)
        }
    }

    @Test fun iconBoundsSanitizeNonFiniteCoordinatesAndDimensions() {
        assertEquals(
            Offset(0f, 0f),
            infinityBoundIconOffset(
                Offset(20f, 20f), Offset.Zero,
                Float.NaN, Float.POSITIVE_INFINITY,
                Float.NaN, Float.POSITIVE_INFINITY
            )
        )
    }
}
