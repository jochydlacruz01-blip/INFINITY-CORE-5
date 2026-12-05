package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InfinityWindowSnapRulesTest {
    @Test fun leftEdgeSnapsWindowToLeftHalfWithoutCoveringReservedDock() {
        val result = infinityResolveWindowEdgeSnap(
            x = 12f, y = 90f, width = 420f, height = 360f,
            viewportWidth = 1000f, viewportHeight = 800f,
            safeTop = 24f, safeBottom = 720f
        )
        requireNotNull(result)
        assertEquals(0f, result.x)
        assertEquals(24f, result.y)
        assertEquals(500f, result.width)
        assertEquals(696f, result.height)
    }

    @Test fun rightEdgeSnapsWindowToRightHalf() {
        val result = infinityResolveWindowEdgeSnap(
            x = 590f, y = 80f, width = 400f, height = 300f,
            viewportWidth = 1000f, viewportHeight = 800f,
            safeTop = 20f, safeBottom = 740f
        )
        requireNotNull(result)
        assertEquals(500f, result.x)
        assertEquals(500f, result.width)
        assertEquals(720f, result.height)
    }

    @Test fun centeredWindowDoesNotSnap() {
        assertNull(
            infinityResolveWindowEdgeSnap(
                x = 200f, y = 120f, width = 400f, height = 300f,
                viewportWidth = 1000f, viewportHeight = 800f
            )
        )
    }

    @Test fun invalidGeometryDoesNotSnap() {
        assertNull(
            infinityResolveWindowEdgeSnap(
                x = Float.NaN, y = 0f, width = 400f, height = 300f,
                viewportWidth = 1000f, viewportHeight = 800f
            )
        )
    }
}
