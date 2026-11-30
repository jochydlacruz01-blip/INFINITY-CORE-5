package com.infinity.core

import org.junit.Assert.*
import org.junit.Test

class InfinityConnectPreflightTest {
    @Test fun privateEndpointIsReadyWithoutVpnAndReportsLocalNetwork() {
        val items = runInfinityConnectPreflight("192.168.1.20", "3389", "user")
        assertTrue(isInfinityPreflightReady(items))
        assertTrue(items.any { it.code == "network.private" && it.severity == InfinityPreflightSeverity.INFO })
        assertTrue(items.any { it.code == "session.unverified" })
    }
    @Test fun publicAddressRequiresVpnAndIsBlockedWithoutIt() {
        val items = runInfinityConnectPreflight("8.8.8.8", "3389", "user")
        assertFalse(isInfinityPreflightReady(items))
        assertTrue(items.any { it.code == "network.vpn_required" && it.severity == InfinityPreflightSeverity.BLOCKED })
    }
    @Test fun publicAddressCanPassLocalGateWhenSystemVpnIsActiveButWarnsAboutRouting() {
        val items = runInfinityConnectPreflight("8.8.8.8", "3389", "user", vpnActive = true)
        assertTrue(isInfinityPreflightReady(items))
        assertTrue(items.any { it.code == "network.vpn" && it.severity == InfinityPreflightSeverity.WARNING })
    }
    @Test fun privateAddressDoesNotRequireVpn() {
        val items = runInfinityConnectPreflight("192.168.1.20", "3389", "user")
        assertTrue(isInfinityPreflightReady(items))
        assertTrue(items.any { it.code == "network.private" })
    }
    @Test fun invalidHostBlocksPreflight() {
        val items = runInfinityConnectPreflight("https://host/path", "3389", "user")
        assertFalse(isInfinityPreflightReady(items))
        assertTrue(items.any { it.code == "host.invalid" && it.severity == InfinityPreflightSeverity.BLOCKED })
    }
    @Test fun invalidPortBlocksPreflight() {
        assertFalse(isInfinityPreflightReady(runInfinityConnectPreflight("host.local", "70000", "user")))
    }
    @Test fun blankUsernameBlocksPreflight() {
        assertFalse(isInfinityPreflightReady(runInfinityConnectPreflight("host.local", "3389", " ")))
    }
    @Test fun customPortProducesWarning() {
        val items = runInfinityConnectPreflight("host.local", "3390", "user")
        assertTrue(items.any { it.code == "port.custom" && it.severity == InfinityPreflightSeverity.WARNING })
    }
}
