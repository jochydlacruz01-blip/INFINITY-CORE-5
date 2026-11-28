package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityDockResponsivePolicyTest {
    @Test fun compactPhoneDockSpacingPreservesRoomForScrollableFavoritesAndTasks() {
        assertEquals(2f, infinityDockOuterSpacingDp(393f, 8f), 0f)
        assertEquals(2f, infinityDockOuterSpacingDp(599f, 18f), 0f)
        assertEquals(8f, infinityDockOuterSpacingDp(600f, 8f), 0f)
        assertEquals(24f, infinityDockOuterSpacingDp(900f, 40f), 0f)
        assertEquals(2f, infinityDockOuterSpacingDp(Float.NaN, 8f), 0f)
    }

    @Test fun phoneViewportUsesScrollableDock() {
        assertTrue(infinityDockRequiresHorizontalScroll(360f))
        assertTrue(infinityDockRequiresHorizontalScroll(599.9f))
    }

    @Test fun tabletViewportKeepsDockInItsFullWidthLayout() {
        assertFalse(infinityDockRequiresHorizontalScroll(600f))
        assertFalse(infinityDockRequiresHorizontalScroll(840f))
    }

    @Test fun startPanelBottomTracksTheMeasuredDockAcrossAdaptiveLayouts() {
        assertEquals(112f, infinityStartPanelBottomPaddingDp(800f, 688f), 0f)
        assertEquals(84f, infinityStartPanelBottomPaddingDp(800f, 716f), 0f)
        assertEquals(88f, infinityStartPanelBottomPaddingDp(800f, 712f), 0f)
    }

    @Test fun startPanelTopTracksTheMeasuredTopDock() {
        assertEquals(96f, infinityStartPanelTopPaddingDp(96f), 0f)
        assertEquals(0f, infinityStartPanelTopPaddingDp(0f), 0f)
        assertEquals(0f, infinityStartPanelTopPaddingDp(Float.NaN), 0f)
        assertEquals(0f, infinityStartPanelTopPaddingDp(Float.NEGATIVE_INFINITY), 0f)
    }

    @Test fun startPanelHeightIsLimitedToTheAreaAboveTheDock() {
        assertEquals(664f, infinityStartPanelMaxHeightDp(688f), 0f)
        assertEquals(1f, infinityStartPanelMaxHeightDp(10f), 0f)
        assertEquals(1f, infinityStartPanelMaxHeightDp(Float.NaN), 0f)
    }

    @Test fun invalidMeasurementsUseConservativeStartPanelInset() {
        assertEquals(112f, infinityStartPanelBottomPaddingDp(800f, Float.NaN), 0f)
        assertEquals(0f, infinityStartPanelBottomPaddingDp(Float.NaN, 688f), 0f)
        assertEquals(0f, infinityStartPanelBottomPaddingDp(800f, 900f), 0f)
    }

    @Test fun invalidViewportFailsSafeToScrollableDock() {
        assertTrue(infinityDockRequiresHorizontalScroll(Float.NaN))
        assertTrue(infinityDockRequiresHorizontalScroll(Float.POSITIVE_INFINITY))
    }
}
