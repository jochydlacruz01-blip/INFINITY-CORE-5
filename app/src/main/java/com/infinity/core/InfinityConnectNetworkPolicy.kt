package com.infinity.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket

/** Gate for diagnostic TCP checks. Public/unknown destinations require an active OS VPN. */
internal enum class InfinityConnectNetworkAccess {
    PRIVATE_NETWORK,
    VPN_TUNNEL,
    VPN_REQUIRED,
    INVALID_ENDPOINT
}

internal fun classifyInfinityConnectNetworkAccess(
    host: String,
    vpnActive: Boolean
): InfinityConnectNetworkAccess {
    if (!isValidInfinityHost(host)) return InfinityConnectNetworkAccess.INVALID_ENDPOINT
    if (isInfinityPrivateAddress(host)) return InfinityConnectNetworkAccess.PRIVATE_NETWORK
    return if (vpnActive) InfinityConnectNetworkAccess.VPN_TUNNEL
    else InfinityConnectNetworkAccess.VPN_REQUIRED
}

private fun isInfinityPrivateAddress(host: String): Boolean {
    val value = host.trim()
    return try {
        when {
            value.contains(':') -> {
                val address = InetAddress.getByName(value.substringBefore('%')) as? Inet6Address
                if (address == null) false else {
                    val bytes = address.address
                    val uniqueLocal = (bytes[0].toInt() and 0xFE) == 0xFC
                    uniqueLocal || address.isLoopbackAddress
                }
            }
            value.matches(Regex("[0-9.]+")) -> {
                val address = InetAddress.getByName(value) as? Inet4Address
                address != null && (address.isSiteLocalAddress || address.isLoopbackAddress)
            }
            else -> false // DNS names are unknown until resolved; require VPN conservatively.
        }
    } catch (_: Exception) {
        false
    }
}

/** A VPN-bound resolver and socket route; DNS must never use the default network. */
internal data class InfinityConnectVpnRoute(
    val resolve: (String) -> InetAddress,
    val bindSocket: (Socket) -> Unit
)

/**
 * Resolves hostnames through the selected Android VPN and binds TCP sockets to that
 * same network. This prevents DNS from escaping through Wi-Fi/mobile on split tunnels.
 */
internal fun infinityActiveVpnRoute(context: Context): InfinityConnectVpnRoute? {
    return try {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val vpnNetwork = manager.activeNetwork ?: return null
        val capabilities = manager.getNetworkCapabilities(vpnNetwork)
        if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) != true) return null
        InfinityConnectVpnRoute(
            resolve = { host -> vpnNetwork.getByName(host) },
            bindSocket = { socket -> vpnNetwork.bindSocket(socket) }
        )
    } catch (_: SecurityException) {
        null
    } catch (_: Exception) {
        null
    }
}
