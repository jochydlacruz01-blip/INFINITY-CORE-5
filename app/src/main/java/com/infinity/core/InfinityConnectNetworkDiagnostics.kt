package com.infinity.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Read-only snapshot of the tablet's current network state. */
internal data class InfinityConnectDeviceNetwork(
    val hasActiveNetwork: Boolean,
    val hasInternetCapability: Boolean,
    val validated: Boolean,
    val vpnActive: Boolean,
    val transport: String
) {
    val summary: String
        get() = when {
            !hasActiveNetwork -> "Tablet sin una red activa."
            !hasInternetCapability -> "Red activa ($transport), pero sin capacidad de Internet."
            !validated -> "Red activa ($transport); Android aún no confirma acceso a Internet."
            else -> "Tablet conectada mediante $transport con acceso a Internet validado."
        }
}

internal fun inspectInfinityConnectDeviceNetwork(context: Context): InfinityConnectDeviceNetwork {
    return try {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return InfinityConnectDeviceNetwork(false, false, false, false, "desconocido")
        val active = manager.activeNetwork
        val capabilities = active?.let(manager::getNetworkCapabilities)
        // The active network is the OS-selected default route. Avoid the
        // deprecated allNetworks enumeration; a VPN must be the active route
        // before CONNECT reports it as protecting ordinary traffic.
        val vpn = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val transport = when {
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true -> "VPN"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true -> "Wi-Fi"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true -> "datos móviles"
            capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true -> "Ethernet"
            active != null -> "red activa"
            else -> "sin conexión"
        }
        InfinityConnectDeviceNetwork(
            hasActiveNetwork = active != null,
            hasInternetCapability = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            validated = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
            vpnActive = vpn,
            transport = transport
        )
    } catch (_: SecurityException) {
        InfinityConnectDeviceNetwork(false, false, false, false, "no disponible")
    } catch (_: Exception) {
        InfinityConnectDeviceNetwork(false, false, false, false, "no disponible")
    }
}

/** Dashboard labels derived only from Android's active-network capabilities. */
internal data class InfinityNetworkSnapshot(
    val summary: String,
    val internetLabel: String,
    val validated: Boolean,
    val wifiLabel: String,
    val wifiConnected: Boolean,
    val vpnLabel: String,
    val vpnActive: Boolean
)

private fun InfinityConnectDeviceNetwork.toDashboardSnapshot(): InfinityNetworkSnapshot {
    val internet = when {
        validated -> "VALIDADO"
        hasInternetCapability -> "SIN VALIDAR"
        hasActiveNetwork -> "SIN INTERNET"
        else -> "SIN CONEXIÓN"
    }
    val wifi = transport == "Wi-Fi"
    val wifiStatus = when {
        wifi -> "CONECTADO"
        transport == "VPN" -> "NO DETERMINADO"
        else -> "NO ES RUTA ACTIVA"
    }
    return InfinityNetworkSnapshot(
        summary = summary,
        internetLabel = internet,
        validated = validated,
        wifiLabel = wifiStatus,
        wifiConnected = wifi,
        vpnLabel = if (vpnActive) "ACTIVA" else "INACTIVA",
        vpnActive = vpnActive
    )
}

/** Polls read-only connectivity state off the UI thread; it does not imply CONNECT pairing. */
@androidx.compose.runtime.Composable
internal fun rememberInfinityNetworkSnapshot(): InfinityNetworkSnapshot {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val snapshot = androidx.compose.runtime.remember(context) {
        androidx.compose.runtime.mutableStateOf(
            InfinityNetworkSnapshot(
                summary = "Consultando el estado de red del dispositivo.",
                internetLabel = "CONSULTANDO",
                validated = false,
                wifiLabel = "CONSULTANDO",
                wifiConnected = false,
                vpnLabel = "CONSULTANDO",
                vpnActive = false
            )
        )
    }
    androidx.compose.runtime.LaunchedEffect(context) {
        while (true) {
            val next = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                inspectInfinityConnectDeviceNetwork(context).toDashboardSnapshot()
            }
            snapshot.value = next
            kotlinx.coroutines.delay(5_000L)
        }
    }
    return snapshot.value
}
