package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityDockResponsivePolicyTest {
    @Test fun phoneViewportUsesScrollableDock() {
        assertTrue(infinityDockRequiresHorizontalScroll(360f))
        assertTrue(infinityDockRequiresHorizontalScroll(599.9f))
    }

    @Test fun tabletViewportKeepsDockInItsFullWidthLayout() {
        assertFalse(infinityDockRequiresHorizontalScroll(600f))
        assertFalse(infinityDockRequiresHorizontalScroll(840f))
    }

    @Test fun compactLandscapeUsesReducedDockReservation() {
        assertEquals(64f, infinityDockReservedHeightDp(915f, true, "infinity", 412f), 0f)
        assertEquals(64f, infinityDockReservedHeightDp(1099f, false, "windows11", 419f), 0f)
        assertEquals(112f, infinityDockReservedHeightDp(915f, true, "infinity", 420f), 0f)
        assertEquals(112f, infinityDockReservedHeightDp(1200f, true, "infinity", 380f), 0f)
        assertEquals(64f, infinityDockReservedHeightDp(915f, true, "infinity", 412f, fluentTaskbar = true), 0f)
        assertEquals(88f, infinityDockReservedHeightDp(915f, true, "infinity", 420f, fluentTaskbar = true), 0f)
        assertEquals(88f, infinityDockReservedHeightDp(1440f, true, "infinity", 900f, fluentTaskbar = true), 0f)
    }

    @Test fun startPanelBottomTracksTheMeasuredDockAcrossAdaptiveLayouts() {
        assertEquals(112f, infinityStartPanelBottomPaddingDp(800f, 688f), 0f)
        assertEquals(84f, infinityStartPanelBottomPaddingDp(800f, 716f), 0f)
        assertEquals(88f, infinityStartPanelBottomPaddingDp(800f, 712f), 0f)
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

    @Test fun compactLandscapePhoneForcesDockScrollingEvenWhenPreferenceIsDisabled() {
        assertTrue(infinityDockMustScroll(915f, 412f))
        assertTrue(infinityDockMustScroll(1099f, 419f))
        assertFalse(infinityDockMustScroll(1100f, 419f))
        assertFalse(infinityDockMustScroll(915f, 420f))
        assertFalse(infinityDockMustScroll(1200f, 380f))
    }

    @Test fun dockPreferenceNeverHidesActionsWhenContentOverflows() {
        assertTrue(infinityDockScrollEnabled(false, 1200f, 900f, 900f, 600f))
        assertTrue(infinityDockScrollEnabled(false, 901f, 900f, 900f, 600f))
        assertFalse(infinityDockScrollEnabled(false, 900f, 900f, 900f, 600f))
        assertTrue(infinityDockScrollEnabled(true, 900f, 900f, 900f, 600f))
    }

    @Test fun dockOverflowMeasurementFailsSafeAndCompactLayoutsRemainScrollable() {
        assertTrue(infinityDockScrollEnabled(false, Float.NaN, 900f, 900f, 600f))
        assertTrue(infinityDockScrollEnabled(false, 900f, Float.NaN, 900f, 600f))
        assertTrue(infinityDockScrollEnabled(false, 500f, 900f, 390f, 800f))
    }

    @Test fun invalidDockViewportForcesScrollingToAvoidClippedActions() {
        assertTrue(infinityDockMustScroll(Float.NaN, 500f))
        assertTrue(infinityDockMustScroll(900f, Float.POSITIVE_INFINITY))
    }

    @Test fun tabletBrandBadgeTracksDockAtBottomAndTop() {
        assertEquals(128f, infinityDesktopBrandBottomPaddingDp(800f, 688f), 0f)
        assertEquals(16f, infinityDesktopBrandBottomPaddingDp(800f, 800f), 0f)
        assertEquals(80f, infinityDesktopBrandBottomPaddingDp(800f, 736f), 0f)
    }

    @Test fun brandBadgePaddingHandlesInvalidMeasurementsSafely() {
        assertEquals(16f, infinityDesktopBrandBottomPaddingDp(Float.NaN, 500f), 0f)
        assertEquals(128f, infinityDesktopBrandBottomPaddingDp(800f, Float.NaN), 0f)
        assertEquals(116f, infinityDesktopBrandBottomPaddingDp(800f, 700f, Float.NaN), 0f)
    }
}
