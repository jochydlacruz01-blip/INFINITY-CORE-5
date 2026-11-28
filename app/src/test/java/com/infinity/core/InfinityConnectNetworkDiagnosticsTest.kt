package com.infinity.core

import org.junit.Assert.assertEquals
import org.junit.Test

class InfinityConnectNetworkDiagnosticsTest {
    @Test fun reportsNoActiveNetwork() {
        val state = InfinityConnectDeviceNetwork(false, false, false, false, "sin conexión")
        assertEquals("Tablet sin una red activa.", state.summary)
    }

    @Test fun distinguishesNetworkWithoutInternetCapability() {
        val state = InfinityConnectDeviceNetwork(true, false, false, false, "Wi-Fi")
        assertEquals("Red activa (Wi-Fi), pero sin capacidad de Internet.", state.summary)
    }

    @Test fun distinguishesUnvalidatedInternet() {
        val state = InfinityConnectDeviceNetwork(true, true, false, true, "VPN")
        assertEquals("Red activa (VPN); Android aún no confirma acceso a Internet.", state.summary)
        assertEquals(true, state.vpnActive)
    }

    @Test fun reportsValidatedCellularConnectivity() {
        val state = InfinityConnectDeviceNetwork(true, true, true, false, "datos móviles")
        assertEquals("Tablet conectada mediante datos móviles con acceso a Internet validado.", state.summary)
    }
}
