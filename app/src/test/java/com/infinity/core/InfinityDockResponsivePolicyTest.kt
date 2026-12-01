package com.infinity.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityDockResponsivePolicyTest {
    @Test fun phoneAlwaysKeepsDockScrollableWhenPreferenceIsOff() {
        assertTrue(infinityDockRequiresHorizontalScroll(360f, false))
        assertTrue(infinityDockRequiresHorizontalScroll(599f, false))
    }

    @Test fun tabletHonorsUserScrollPreference() {
        assertFalse(infinityDockRequiresHorizontalScroll(600f, false))
        assertFalse(infinityDockRequiresHorizontalScroll(900f, false))
        assertTrue(infinityDockRequiresHorizontalScroll(900f, true))
    }

    @Test fun invalidWidthsDoNotForcePhoneScrolling() {
        assertFalse(infinityDockRequiresHorizontalScroll(Float.NaN, false))
        assertFalse(infinityDockRequiresHorizontalScroll(0f, false))
    }
}
