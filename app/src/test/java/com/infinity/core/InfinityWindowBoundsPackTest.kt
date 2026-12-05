package com.infinity.core

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityWindowBoundsPackTest {
    @Test fun oversizedPositionIsClampedAndWindowRemainsReachable() {
        val p = infinityClampWindowPosition(Offset(900f, 800f), Size(300f, 250f), Size(500f, 400f))
        assertEquals(248f, p.x, 0f)
        assertEquals(198f, p.y, 0f)
    }

    @Test fun negativeCoordinatesRecoverToOrigin() {
        val p = infinityClampWindowPosition(Offset(-100f, -50f), Size(200f, 100f), Size(400f, 300f))
        assertEquals(0f, p.x, 0f)
        assertEquals(0f, p.y, 0f)
    }

    @Test fun invalidGeometryReturnsFinitePosition() {
        val p = infinityClampWindowPosition(Offset(Float.NaN, Float.POSITIVE_INFINITY), Size(Float.NaN, -1f), Size(Float.NaN, Float.POSITIVE_INFINITY))
        assertTrue(p.x.isFinite() && p.y.isFinite())
        assertEquals(0f, p.x, 0f)
        assertEquals(0f, p.y, 0f)
    }
    @Test fun restoredWindowFitsSmallerViewportWithoutGrowing() {
        val fitted = infinityFitWindowSize(Size(900f, 600f), Size(480f, 320f))
        assertEquals(480f, fitted.width, 0f)
        assertEquals(320f, fitted.height, 0f)
    }

    @Test fun restoredWindowKeepsSizeWhenViewportHasRoom() {
        val fitted = infinityFitWindowSize(Size(500f, 300f), Size(1200f, 800f))
        assertEquals(500f, fitted.width, 0f)
        assertEquals(300f, fitted.height, 0f)
    }

    @Test fun restoredWindowUsesViewportAsMinimumOnCompactScreens() {
        val fitted = infinityFitWindowSize(Size(800f, 600f), Size(120f, 90f))
        assertEquals(120f, fitted.width, 0f)
        assertEquals(90f, fitted.height, 0f)
    }

    @Test fun invalidRestoredSizeAndViewportNeverProduceNan() {
        val fitted = infinityFitWindowSize(
            Size(Float.NaN, Float.POSITIVE_INFINITY),
            Size(Float.NaN, -1f)
        )
        assertEquals(Size.Zero, fitted)
        assertTrue(fitted.width.isFinite() && fitted.height.isFinite())
    }

}
