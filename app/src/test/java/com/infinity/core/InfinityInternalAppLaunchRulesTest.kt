package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityInternalAppLaunchRulesTest {
    @Test fun compatibleAppsDefaultToInternalAndCanBeOverridden() {
        assertEquals(InfinityAppLaunchMode.INTERNAL, infinityResolveAppLaunchMode(null, true))
        assertEquals(InfinityAppLaunchMode.INTERNAL, infinityResolveAppLaunchMode("internal", true))
        assertEquals(InfinityAppLaunchMode.EXTERNAL, infinityResolveAppLaunchMode("external", true))
    }

    @Test fun incompatibleNativeAppsAlwaysRemainExternal() {
        assertEquals(InfinityAppLaunchMode.EXTERNAL, infinityResolveAppLaunchMode(null, false))
        assertEquals(InfinityAppLaunchMode.EXTERNAL, infinityResolveAppLaunchMode("internal", false))
    }

    @Test fun appWindowIdentityAndPreferenceKeyAreStableAndOpaque() {
        val packageName = "com.example.productivity"
        assertEquals(infinityInternalAppWindowKind(packageName), infinityInternalAppWindowKind(packageName))
        assertEquals(infinityAppLaunchModePreferenceKey(packageName), infinityAppLaunchModePreferenceKey(packageName))
        assertNotEquals(infinityInternalAppWindowKind(packageName), infinityInternalAppWindowKind("com.example.browser"))
        assertFalse(infinityAppLaunchModePreferenceKey(packageName).contains("example"))
        assertTrue(infinityIsInternalAppWindowKind(infinityInternalAppWindowKind(packageName)))
        assertFalse(infinityIsInternalAppWindowKind("app_invalid"))
    }

    @Test fun internalWebSurfaceRequiresHttpsDnsOrigin() {
        assertEquals(
            "https://app.example.com/dashboard",
            infinityValidateInternalAppWebUrl("https://app.example.com/dashboard")
        )
        listOf(
            "http://app.example.com",
            "file:///data/local/tmp/index.html",
            "javascript:alert(1)",
            "https://user:pass@app.example.com",
            "https://localhost",
            "https://panel.local",
            "https://127.0.0.1",
            "https://[::1]",
            "https://app.example.com:0"
        ).forEach { assertNull("Must reject $it", infinityValidateInternalAppWebUrl(it)) }
        assertNull(infinityValidateInternalAppWebUrl(null))
        assertNull(infinityValidateInternalAppWebUrl("x".repeat(2049)))
    }
}
