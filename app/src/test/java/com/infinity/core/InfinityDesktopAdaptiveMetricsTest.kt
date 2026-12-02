package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityDesktopAdaptiveMetricsTest {
    @Test
    fun portraitPhoneUsesCompactLayout() {
        val metrics = infinityDesktopAdaptiveMetrics(393f, 852f)

        assertTrue(metrics.isCompactPhone)
        assertFalse(metrics.isLargeDesktop)
        assertEquals(88f, metrics.itemWidthDp)
        assertEquals(12f, metrics.leftInsetDp)
        assertEquals(104f, metrics.bottomInsetDp)
    }

    @Test
    fun landscapePhoneRemainsCompactAboveSixHundredDp() {
        val metrics = infinityDesktopAdaptiveMetrics(844f, 390f)

        assertTrue(metrics.isCompactPhone)
        assertFalse(metrics.isLargeDesktop)
        assertEquals(88f, metrics.itemWidthDp)
    }

    @Test
    fun tabletKeepsIntermediateDesktopGeometry() {
        val metrics = infinityDesktopAdaptiveMetrics(962f, 601f)

        assertFalse(metrics.isCompactPhone)
        assertFalse(metrics.isLargeDesktop)
        assertEquals(116f, metrics.itemWidthDp)
        assertEquals(16f, metrics.leftInsetDp)
    }

    @Test
    fun largeDesktopUsesExpandedGeometry() {
        val metrics = infinityDesktopAdaptiveMetrics(1440f, 900f)

        assertFalse(metrics.isCompactPhone)
        assertTrue(metrics.isLargeDesktop)
        assertEquals(132f, metrics.itemWidthDp)
        assertEquals(224f, metrics.badgeSizeDp)
    }

    @Test
    fun invalidViewportFallsBackToSafeIntermediateGeometry() {
        listOf(
            Float.NaN to 800f,
            Float.POSITIVE_INFINITY to 800f,
            800f to Float.NaN,
            0f to 800f,
            800f to -1f
        ).forEach { (width, height) ->
            val metrics = infinityDesktopAdaptiveMetrics(width, height)
            assertFalse(metrics.isCompactPhone)
            assertFalse(metrics.isLargeDesktop)
            assertEquals(116f, metrics.itemWidthDp)
            assertTrue(metrics.itemWidthDp.isFinite())
            assertTrue(metrics.itemHeightDp.isFinite())
        }
    }
}
