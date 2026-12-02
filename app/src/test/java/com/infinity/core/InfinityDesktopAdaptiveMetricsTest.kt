package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityDesktopAdaptiveMetricsTest {
    @Test fun compactPhoneUsesDenserGridAndFitsSevenCoreShortcutsAt360dp() {
        val metrics = infinityDesktopAdaptiveMetrics(360f, 640f)
        assertTrue(metrics.isCompactPhone)
        assertEquals(88f, metrics.itemWidthDp, 0f)
        assertEquals(108f, metrics.itemHeightDp, 0f)
        assertEquals(100f, metrics.topInsetDp, 0f)
        assertEquals(104f, metrics.bottomInsetDp, 0f)
        assertEquals(48f, metrics.badgeSizeDp, 0f)
        val placement = placeSeven(metrics, 360f, 640f)
        assertEquals(7, placement.positions.size)
        assertTrue(placement.overflowIds.isEmpty())
        assertEquals(7, placement.positions.values.toSet().size)
    }

    @Test fun narrowPhoneReportsOverflowWithoutStackingIcons() {
        val metrics = infinityDesktopAdaptiveMetrics(320f, 520f)
        assertTrue(metrics.isCompactPhone)
        val placement = placeSeven(metrics, 320f, 520f)
        assertEquals(6, placement.positions.size)
        assertEquals(listOf("item-7"), placement.overflowIds)
        assertEquals(placement.positions.size, placement.positions.values.toSet().size)
    }

    @Test fun landscapePhoneKeepsCompactDesktopGeometry() {
        val metrics = infinityDesktopAdaptiveMetrics(800f, 380f)
        assertTrue(metrics.isCompactPhone)
        assertFalse(metrics.isLargeDesktop)
        assertEquals(88f, metrics.itemWidthDp, 0f)
        assertEquals(108f, metrics.itemHeightDp, 0f)
        assertEquals(100f, metrics.topInsetDp, 0f)
        assertEquals(104f, metrics.bottomInsetDp, 0f)
    }

    @Test fun tabletKeepsExistingDesktopGeometry() {
        val metrics = infinityDesktopAdaptiveMetrics(800f, 900f)
        assertFalse(metrics.isCompactPhone)
        assertEquals(116f, metrics.itemWidthDp, 0f)
        assertEquals(150f, metrics.itemHeightDp, 0f)
        assertEquals(118f, metrics.topInsetDp, 0f)
        assertEquals(168f, metrics.bottomInsetDp, 0f)
        assertEquals(62f, metrics.badgeSizeDp, 0f)
    }

    @Test fun largeDesktopUsesRoomierIconGridAndInsets() {
        val metrics = infinityDesktopAdaptiveMetrics(1440f, 900f)
        assertFalse(metrics.isCompactPhone)
        assertTrue(metrics.isLargeDesktop)
        assertEquals(132f, metrics.itemWidthDp, 0f)
        assertEquals(166f, metrics.itemHeightDp, 0f)
        assertEquals(132f, metrics.topInsetDp, 0f)
        assertEquals(184f, metrics.bottomInsetDp, 0f)
        assertEquals(72f, metrics.badgeSizeDp, 0f)
    }

    @Test fun tabletKeepsLargeDesktopModeDisabled() {
        val metrics = infinityDesktopAdaptiveMetrics(800f, 900f)
        assertFalse(metrics.isLargeDesktop)
    }

    @Test fun invalidOrZeroWidthDoesNotSelectCompactPhoneMode() {
        assertFalse(infinityDesktopAdaptiveMetrics(Float.NaN, 600f).isCompactPhone)
        assertFalse(infinityDesktopAdaptiveMetrics(Float.NaN, 600f).isLargeDesktop)
        assertFalse(infinityDesktopAdaptiveMetrics(0f, 600f).isCompactPhone)
    }

    private fun placeSeven(metrics: InfinityDesktopAdaptiveMetrics, width: Float, height: Float) =
        infinityDesktopViewportPlacement(
            (1..7).map { "item-$it" }, width, height,
            metrics.itemWidthDp, metrics.itemHeightDp,
            metrics.leftInsetDp, metrics.topInsetDp,
            metrics.rightInsetDp, metrics.bottomInsetDp,
            metrics.horizontalGapDp, metrics.verticalGapDp
        )
}
