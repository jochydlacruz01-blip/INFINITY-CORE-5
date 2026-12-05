package com.infinity.core

import java.nio.charset.StandardCharsets
import java.util.Base64

internal data class InfinityConnectSavedRdpCredentials(
    val serverPin: String,
    val username: String,
    val domain: String,
    val password: String
)

/**
 * Strict, versioned codec for the optional encrypted RDP credential-vault payload.
 * The caller must store the encoded value in InfinityConnectCredentialVault; this codec
 * never writes credentials to preferences or files.
 */
internal object InfinityConnectSavedRdpCredentialCodec {
    private const val VERSION = "INFINITY-RDP-CREDENTIALS-V1"
    private const val MAX_ENCODED_BYTES = 4096

    fun encode(credentials: InfinityConnectSavedRdpCredentials): String {
        val pin = credentials.serverPin.filterNot { it == ':' }.uppercase()
        require(pin.matches(Regex("[0-9A-F]{64}"))) { "RDP certificate pin is invalid." }
        require(credentials.username.isNotBlank() && credentials.username.length <= 128)
        require(credentials.domain.length <= 128)
        require(credentials.password.isNotEmpty() && credentials.password.length <= 256)

        val fields = listOf(pin, credentials.username, credentials.domain, credentials.password)
        val encoded = fields.map { value ->
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            try {
                Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } finally {
                bytes.fill(0)
            }
        }
        return (listOf(VERSION) + encoded).joinToString("\n").also {
            require(it.toByteArray(StandardCharsets.UTF_8).size <= MAX_ENCODED_BYTES)
        }
    }

    fun decode(encoded: String): InfinityConnectSavedRdpCredentials? {
        if (encoded.isEmpty() || encoded.toByteArray(StandardCharsets.UTF_8).size > MAX_ENCODED_BYTES) return null
        val parts = encoded.split('\n')
        if (parts.size != 5 || parts[0] != VERSION) return null
        val values = parts.drop(1).mapIndexed { index, part ->
            if ((part.isEmpty() && index != 2) || part.length > 1024 ||
                part.any { it !in 'A'..'Z' && it !in 'a'..'z' && it !in '0'..'9' && it != '-' && it != '_' }
            ) return null
            val bytes = if (part.isEmpty()) ByteArray(0) else
                runCatching { Base64.getUrlDecoder().decode(part) }.getOrNull() ?: return null
            try {
                if (Base64.getUrlEncoder().withoutPadding().encodeToString(bytes) != part) return null
                if (bytes.size > 512) return null
                String(bytes, StandardCharsets.UTF_8)
            } finally {
                bytes.fill(0)
            }
        }
        val pin = values[0]
        val username = values[1]
        val domain = values[2]
        val password = values[3]
        if (!pin.matches(Regex("[0-9A-F]{64}")) ||
            username.isBlank() || username.length > 128 ||
            domain.length > 128 || password.isEmpty() || password.length > 256
        ) return null
        return InfinityConnectSavedRdpCredentials(pin, username, domain, password)
    }
}
