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
    fun tabletPortraitAndMidSizeDisplaysKeepTabletNavigation() {
        assertEquals(InfinityDashboardLayoutClass.TABLET, infinityDashboardLayoutClass(900f))
        // Galaxy Tab S7 FE portrait is approximately 1067dp wide at 240dpi.
        assertEquals(InfinityDashboardLayoutClass.TABLET, infinityDashboardLayoutClass(1067f, 1600f))
        assertEquals(InfinityDashboardLayoutClass.TABLET, infinityDashboardLayoutClass(1199f))
    }

    @Test
    fun desktopUsesFourModuleDashboardRowOnlyAtWideDesktopBreakpoint() {
        assertEquals(InfinityDashboardLayoutClass.DESKTOP, infinityDashboardLayoutClass(1200f))
        assertEquals(InfinityDashboardLayoutClass.DESKTOP, infinityDashboardLayoutClass(1440f))
    }

    @Test
    fun shortLandscapePhonesKeepTheCompactDashboardUntilTabletWidth() {
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(915f, 412f))
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(1099f, 419f))
        assertEquals(InfinityDashboardLayoutClass.TABLET, infinityDashboardLayoutClass(1100f, 419f))
        assertEquals(InfinityDashboardLayoutClass.TABLET, infinityDashboardLayoutClass(915f, 420f))
    }

    @Test
    fun shortLandscapeCompactDashboardReclaimsVerticalSpace() {
        assertEquals(
            InfinityDashboardVerticalInsets(64f, 72f),
            infinityDashboardVerticalInsets(InfinityDashboardLayoutClass.COMPACT_PHONE, 412f)
        )
        assertEquals(
            InfinityDashboardVerticalInsets(88f, 104f),
            infinityDashboardVerticalInsets(InfinityDashboardLayoutClass.COMPACT_PHONE, 420f)
        )
    }

    @Test
    fun tabletAndDesktopKeepTheirEstablishedDashboardInsets() {
        assertEquals(InfinityDashboardVerticalInsets(96f, 92f), infinityDashboardVerticalInsets(InfinityDashboardLayoutClass.TABLET, 700f))
        assertEquals(InfinityDashboardVerticalInsets(104f, 92f), infinityDashboardVerticalInsets(InfinityDashboardLayoutClass.DESKTOP, 900f))
    }

    @Test
    fun invalidHeightDoesNotTriggerShortLandscapeInsets() {
        assertEquals(
            InfinityDashboardVerticalInsets(88f, 104f),
            infinityDashboardVerticalInsets(InfinityDashboardLayoutClass.COMPACT_PHONE, Float.NaN)
        )
    }

    @Test
    fun invalidWidthFallsBackToCompactLayout() {
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(Float.NaN))
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(Float.POSITIVE_INFINITY))
        assertEquals(InfinityDashboardLayoutClass.COMPACT_PHONE, infinityDashboardLayoutClass(0f))
    }
    @Test
    fun dashboardAndDesktopShellUseMatchingResponsiveClasses() {
        val viewports = listOf(
            320f to 640f,
            599f to 900f,
            600f to 900f,
            899f to 419f,
            900f to 420f,
            1024f to 768f,
            1067f to 1600f,
            1099f to 419f,
            1100f to 419f,
            1199f to 800f,
            1200f to 800f,
            1600f to 1067f
        )

        viewports.forEach { (width, height) ->
            val dashboardClass = infinityDashboardLayoutClass(width, height)
            val desktopMetrics = infinityDesktopAdaptiveMetrics(width, height)

            assertEquals(
                "Compact layout mismatch at $width x $height dp",
                dashboardClass == InfinityDashboardLayoutClass.COMPACT_PHONE,
                desktopMetrics.isCompactPhone
            )
            assertEquals(
                "Desktop layout mismatch at $width x $height dp",
                dashboardClass == InfinityDashboardLayoutClass.DESKTOP,
                desktopMetrics.isLargeDesktop
            )
        }
    }

}
