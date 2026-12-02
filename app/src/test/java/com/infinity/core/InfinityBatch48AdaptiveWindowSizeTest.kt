package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Test

class InfinityBatch48AdaptiveWindowSizeTest {
    @Test fun phoneWindowFitsAvailableWidthAndHeight() {
        assertEquals(336f to 330f, infinityInitialWindowSize(360f, 700f))
        assertEquals(296f to 90f, infinityInitialWindowSize(320f, 240f))
    }

    @Test fun windowSizeSanitizesNonFiniteValues() {
        assertEquals(1f to 1f, infinityInitialWindowSize(Float.NaN, Float.POSITIVE_INFINITY))
        // Invalid preferred dimensions fall back to the usable viewport; invalid margins become zero.
        assertEquals(100f to 100f, infinityInitialWindowSize(100f, 100f, Float.NaN, Float.NEGATIVE_INFINITY, Float.NaN, Float.NaN))
    }

    @Test fun desktopKeepsEstablishedWindowDimensions() {
        assertEquals(370f to 330f, infinityInitialWindowSize(1200f, 900f))
    }

    @Test fun largeDesktopGetsWiderDefaultWindow() {
        assertEquals(620f to 560f, infinityAdaptiveInitialWindowSize(1200f, 900f))
        assertEquals(720f to 560f, infinityAdaptiveInitialWindowSize(1800f, 1000f))
    }

    @Test fun largeDesktopWindowStillFitsConstrainedViewport() {
        assertEquals(620f to 320f, infinityAdaptiveInitialWindowSize(1200f, 500f))
    }

    @Test fun phoneAndTabletKeepExistingWindowDimensions() {
        assertEquals(370f to 330f, infinityAdaptiveInitialWindowSize(1199f, 900f))
    }

    @Test fun initialPositionUsesAdaptiveWindowDimensions() {
        val (width, height) = infinityInitialWindowSize(360f, 700f)
        val (x, y) = infinityInitialWindowPosition(0, 360f, 700f, width, height)
        assertEquals(24f, x, 0f)
        assertEquals(75f, y, 0f)
        assertEquals(true, x + width <= 360f)
        assertEquals(true, y + height <= 700f)
    }

    @Test fun resizeBoundsKeepLargeDesktopWindowAboveDock() {
        assertEquals(688f to 664f, infinityAvailableWindowResizeBounds(12f, 12f, 1200f, 800f, 124f))
    }

    @Test fun resizeBoundsSanitizeInvalidGeometry() {
        assertEquals(1f to 1f, infinityAvailableWindowResizeBounds(Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NaN, Float.NaN))
    }

    @Test fun resizeBoundsDoNotBecomeNegativeNearViewportEdges() {
        assertEquals(1f to 1f, infinityAvailableWindowResizeBounds(900f, 900f, 800f, 700f, 140f))
    }

}
