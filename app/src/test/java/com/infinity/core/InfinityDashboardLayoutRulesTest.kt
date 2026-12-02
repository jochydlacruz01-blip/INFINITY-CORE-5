package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Test

class InfinityDashboardLayoutRulesTest {
    @Test
    fun compactPhonesUseNarrowDashboardClass() {
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(320f))
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(599f))
    }

    @Test
    fun tabletsUseIntermediateDashboardClass() {
        assertEquals(InfinityDashboardLayoutClass.TABLET, infinityDashboardLayoutClass(600f))
        assertEquals(InfinityDashboardLayoutClass.TABLET, infinityDashboardLayoutClass(899f))
    }

    @Test
    fun desktopUsesFourModuleDashboardRow() {
        assertEquals(InfinityDashboardLayoutClass.DESKTOP, infinityDashboardLayoutClass(900f))
        assertEquals(InfinityDashboardLayoutClass.DESKTOP, infinityDashboardLayoutClass(1440f))
    }

    @Test
    fun shortLandscapePhonesKeepTheCompactDashboardUntilTabletWidth() {
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(915f, 412f))
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(1099f, 419f))
        assertEquals(InfinityDashboardLayoutClass.DESKTOP, infinityDashboardLayoutClass(1100f, 419f))
        assertEquals(InfinityDashboardLayoutClass.DESKTOP, infinityDashboardLayoutClass(915f, 420f))
    }

    @Test
    fun invalidWidthFallsBackToCompactLayout() {
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(Float.NaN))
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(Float.POSITIVE_INFINITY))
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(0f))
    }
}
