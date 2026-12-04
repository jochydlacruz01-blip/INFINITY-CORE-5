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
    fun extraWideLandscapePhoneStaysCompactUntilTabletWidth() {
        val phone = infinityDesktopAdaptiveMetrics(915f, 412f)
        assertTrue(phone.isCompactPhone)
        assertFalse(phone.isLargeDesktop)
        assertEquals(88f, phone.itemWidthDp)
        val narrowTablet = infinityDesktopAdaptiveMetrics(1099f, 419f)
        assertTrue(narrowTablet.isCompactPhone)
        val tablet = infinityDesktopAdaptiveMetrics(1100f, 419f)
        assertFalse(tablet.isCompactPhone)
        assertFalse(tablet.isLargeDesktop)
    }

    @Test
    fun compactLandscapeReclaimsVerticalSpaceForDesktopGrid() {
        val landscape = infinityDesktopAdaptiveMetrics(844f, 390f)
        val portrait = infinityDesktopAdaptiveMetrics(393f, 852f)
        assertTrue(landscape.isCompactPhone)
        assertEquals(76f, landscape.topInsetDp)
        assertEquals(76f, landscape.bottomInsetDp)
        assertEquals(96f, landscape.itemHeightDp)
        assertEquals(100f, portrait.topInsetDp)
        assertEquals(104f, portrait.bottomInsetDp)
        assertEquals(108f, portrait.itemHeightDp)
    }

    @Test
    fun tabletKeepsIntermediateDesktopGeometry() {
        val metrics = infinityDesktopAdaptiveMetrics(1067f, 1600f)
        assertFalse(metrics.isCompactPhone)
        assertFalse(metrics.isLargeDesktop)
        assertEquals(116f, metrics.itemWidthDp)
        assertEquals(16f, metrics.leftInsetDp)
    }

    @Test
    fun shortWideViewportReclaimsVerticalSpaceWithoutChangingWidthClass() {
        val tablet = infinityDesktopAdaptiveMetrics(1100f, 400f)
        assertFalse(tablet.isCompactPhone)
        assertFalse(tablet.isLargeDesktop)
        assertEquals(76f, tablet.topInsetDp)
        assertEquals(88f, tablet.bottomInsetDp)
        val desktop = infinityDesktopAdaptiveMetrics(1440f, 400f)
        assertTrue(desktop.isLargeDesktop)
        assertEquals(76f, desktop.topInsetDp)
        assertEquals(88f, desktop.bottomInsetDp)
    }

    @Test
    fun largeDesktopUsesExpandedGeometry() {
        val metrics = infinityDesktopAdaptiveMetrics(1440f, 900f)
        assertFalse(metrics.isCompactPhone)
        assertTrue(metrics.isLargeDesktop)
        assertEquals(132f, metrics.itemWidthDp)
        assertEquals(72f, metrics.badgeSizeDp)
    }

    @Test
    fun invalidViewportFallsBackToSafeIntermediateGeometry() {
        listOf(
            Float.NaN to 800f, Float.POSITIVE_INFINITY to 800f,
            800f to Float.NaN, 0f to 800f, 800f to -1f
        ).forEach { (width, height) ->
            val metrics = infinityDesktopAdaptiveMetrics(width, height)
            assertFalse(metrics.isCompactPhone)
            assertFalse(metrics.isLargeDesktop)
            assertEquals(116f, metrics.itemWidthDp)
            assertTrue(metrics.itemWidthDp.isFinite())
            assertTrue(metrics.itemHeightDp.isFinite())
        }
    }

    @Test
    fun everyViewportClassProducesFinitePositiveGeometry() {
        val viewports = listOf(
            320f to 640f, 599f to 900f, 600f to 900f, 899f to 419f,
            900f to 420f, 1024f to 768f, 1067f to 1600f, 1099f to 419f,
            1100f to 400f, 1199f to 800f, 1200f to 800f, 1920f to 1080f
        )
        viewports.forEach { (width, height) ->
            val metrics = infinityDesktopAdaptiveMetrics(width, height)
            listOf(
                metrics.itemWidthDp, metrics.itemHeightDp, metrics.leftInsetDp,
                metrics.topInsetDp, metrics.rightInsetDp, metrics.bottomInsetDp,
                metrics.horizontalGapDp, metrics.verticalGapDp, metrics.tileWidthDp,
                metrics.tilePaddingDp, metrics.badgeSizeDp
            ).forEach { value ->
                assertTrue("Invalid metric $value for $width x $height", value.isFinite() && value > 0f)
            }
        }
    }

    @Test
    fun breakpointTransitionsAreDeterministic() {
        assertTrue(infinityDesktopAdaptiveMetrics(599f, 900f).isCompactPhone)
        assertFalse(infinityDesktopAdaptiveMetrics(600f, 900f).isCompactPhone)
        assertTrue(infinityDesktopAdaptiveMetrics(899f, 419f).isCompactPhone)
        assertFalse(infinityDesktopAdaptiveMetrics(1100f, 400f).isCompactPhone)
        assertFalse(infinityDesktopAdaptiveMetrics(1199f, 800f).isLargeDesktop)
        assertTrue(infinityDesktopAdaptiveMetrics(1200f, 800f).isLargeDesktop)
    }
}
