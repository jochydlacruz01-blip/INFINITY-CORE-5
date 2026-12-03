package com.infinity.core

import java.net.Inet6Address
import java.net.InetAddress

/** Restricts Companion endpoints to private LAN/VPN IPs or signed Tailscale MagicDNS names resolving only to tailnet addresses. */
internal object InfinityConnectPrivateEndpointPolicy {
    fun isAllowedHost(host: String): Boolean {
        val value = host.trim().removePrefix("[").removeSuffix("]")
        if (value.isEmpty() || '%' in value) return false

        if (value.endsWith(".ts.net", ignoreCase = true)) {
            val host = value.lowercase()
            if (host.length > 253 || host.split('.').any { label ->
                    label.isEmpty() || label.length > 63 || label.first() == '-' || label.last() == '-' ||
                        label.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' }
                }) return false
            // MagicDNS names are accepted only when every resolved address is in Tailscale's
            // IPv4 CGNAT or IPv6 ULA ranges. TLS hostname validation and the QR-signed leaf pin
            // remain mandatory for every connection.
            val resolved = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return false
            return resolved.isNotEmpty() && resolved.all { address ->
                if (address is Inet6Address) {
                    val bytes = address.address
                    bytes.size == 16 && bytes[0] == 0xfd.toByte() &&
                        bytes[1] == 0x7a.toByte() && bytes[2] == 0x11.toByte() &&
                        bytes[3] == 0x5c.toByte() && bytes[4] == 0xa1.toByte() &&
                        bytes[5] == 0xe0.toByte()
                } else {
                    val bytes = address.address
                    bytes.size == 4 && (bytes[0].toInt() and 0xff) == 100 &&
                        (bytes[1].toInt() and 0xff) in 64..127
                }
            }
        }

        return if (':' in value) {
            val address = runCatching { InetAddress.getByName(value) }.getOrNull() as? Inet6Address ?: return false
            val bytes = address.address
            (bytes[0].toInt() and 0xFE) == 0xFC
        } else {
            val octets = value.split('.')
            if (octets.size != 4 || octets.any {
                it.isEmpty() || (it.length > 1 && it.startsWith('0')) || !it.all(Char::isDigit)
            }) return false
            val bytes = octets.map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return false }
            val a = bytes[0]
            val b = bytes[1]
            a == 10 || (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) || (a == 100 && b in 64..127)
        }
    }
}
