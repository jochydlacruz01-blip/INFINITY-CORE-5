package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Test

class InfinityConnectNetworkPolicyTest {
    @Test fun privateIpv4CanBeCheckedWithoutVpn() {
        assertEquals(
            InfinityConnectNetworkAccess.PRIVATE_NETWORK,
            classifyInfinityConnectNetworkAccess("192.168.1.25", vpnActive = false)
        )
        assertEquals(
            InfinityConnectNetworkAccess.PRIVATE_NETWORK,
            classifyInfinityConnectNetworkAccess("10.0.0.8", vpnActive = false)
        )
    }

    @Test fun loopbackRemainsAvailableForLocalProbeTests() {
        assertEquals(
            InfinityConnectNetworkAccess.PRIVATE_NETWORK,
            classifyInfinityConnectNetworkAccess("127.0.0.1", vpnActive = false)
        )
    }

    @Test fun publicIpv4AndDnsRequireVpn() {
        assertEquals(
            InfinityConnectNetworkAccess.VPN_REQUIRED,
            classifyInfinityConnectNetworkAccess("8.8.8.8", vpnActive = false)
        )
        assertEquals(
            InfinityConnectNetworkAccess.VPN_REQUIRED,
            classifyInfinityConnectNetworkAccess("pc.example.com", vpnActive = false)
        )
    }

    @Test fun publicAndDnsTargetsUseVpnGateWhenSystemVpnIsActive() {
        assertEquals(
            InfinityConnectNetworkAccess.VPN_TUNNEL,
            classifyInfinityConnectNetworkAccess("8.8.8.8", vpnActive = true)
        )
        assertEquals(
            InfinityConnectNetworkAccess.VPN_TUNNEL,
            classifyInfinityConnectNetworkAccess("pc.example.com", vpnActive = true)
        )
    }

    @Test fun uniqueLocalIpv6IsPrivateButGlobalIpv6RequiresVpn() {
        assertEquals(
            InfinityConnectNetworkAccess.PRIVATE_NETWORK,
            classifyInfinityConnectNetworkAccess("fd12:3456:789a::1", vpnActive = false)
        )
        assertEquals(
            InfinityConnectNetworkAccess.VPN_REQUIRED,
            classifyInfinityConnectNetworkAccess("2001:4860:4860::8888", vpnActive = false)
        )
    }
}
