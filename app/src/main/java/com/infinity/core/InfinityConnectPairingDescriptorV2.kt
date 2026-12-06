package com.infinity.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.interfaces.ECPublicKey
import java.util.UUID

/** Verifies the CA-signed, credential-free Windows connection locator carried beside a V1 challenge. */
internal object InfinityConnectPairingDescriptorV2 {
    private val magic = "INFCQR02".toByteArray(Charsets.US_ASCII)
    private val domain = "INFINITY-CONNECT-QR-LOCATOR-V2\u0000".toByteArray(Charsets.US_ASCII)
    private const val VERSION = 2
    private const val MAX_BYTES = 1024

    data class Descriptor(
        val requestId: UUID,
        val companionDeviceId: UUID,
        val issuedAtUnixMs: Long,
        val expiresAtUnixMs: Long,
        val host: String,
        val port: Int,
        val serverCertificateSha256: ByteArray,
        val authoritySha256: ByteArray,
        val clientAuthoritySha256: ByteArray = authoritySha256
    )

    fun parseAndVerify(
        encoded: ByteArray,
        authorityCertificateDer: ByteArray,
        challenge: InfinityConnectPairingChallengeV1.Challenge,
        nowMillis: Long
    ): Descriptor? {
        if (encoded.size !in 150..MAX_BYTES || authorityCertificateDer.isEmpty() ||
            authorityCertificateDer.size > 64 * 1024 || nowMillis < 0) return null
        return try {
            val input = ByteBuffer.wrap(encoded).order(ByteOrder.BIG_ENDIAN)
            val actualMagic = ByteArray(magic.size).also(input::get)
            if (!actualMagic.contentEquals(magic) || input.short.toInt() != VERSION) return null
            val requestId = uuid(input.bytes(16)) ?: return null
            val companionId = uuid(input.bytes(16)) ?: return null
            val issued = input.long
            val expires = input.long
            val port = input.short.toInt() and 0xffff
            val hostLength = input.short.toInt() and 0xffff
            if (hostLength !in 1..253 || input.remaining() < hostLength + 66) return null
            val hostBytes = input.bytes(hostLength)
            if (hostBytes.any { (it.toInt() and 0xff) !in 0x21..0x7e }) return null
            val host = hostBytes.toString(Charsets.US_ASCII)
            val serverPin = input.bytes(32)
            val caPin = input.bytes(32)
            val unsignedLength = input.position()
            val signatureLength = input.short.toInt() and 0xffff
            if (signatureLength !in 8..104 || input.remaining() != signatureLength) return null
            val signature = input.bytes(signatureLength)

            if (requestId != challenge.requestId || companionId != challenge.companionDeviceId ||
                issued != challenge.issuedAtUnixMs || expires != challenge.expiresAtUnixMs ||
                port !in 1024..65535 || normalizeDnsHost(host) != host ||
                issued < 0 || expires <= issued ||
                expires - issued > InfinityConnectPairingChallengeV1.MAX_LIFETIME_MILLIS ||
                (issued > nowMillis && issued - nowMillis > 30_000L) || nowMillis >= expires ||
                challenge.caSha256.size != 32 || !MessageDigest.isEqual(caPin, challenge.caSha256))
                return null

            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(authorityCertificateDer.inputStream()) as? java.security.cert.X509Certificate
                ?: return null
            certificate.checkValidity(java.util.Date(nowMillis))
            if (certificate.basicConstraints < 0) return null
            val usage = certificate.keyUsage
            if (usage == null || usage.size <= 5 || !usage[5]) return null
            val key = certificate.publicKey as? ECPublicKey ?: return null
            if (key.params.curve.field.fieldSize != 384) return null
            val actualCaPin = MessageDigest.getInstance("SHA-256").digest(authorityCertificateDer)
            if (!MessageDigest.isEqual(actualCaPin, caPin)) return null

            val signed = ByteArray(domain.size + unsignedLength)
            domain.copyInto(signed)
            encoded.copyInto(signed, domain.size, 0, unsignedLength)
            val verifier = Signature.getInstance("SHA384withECDSA")
            verifier.initVerify(key)
            verifier.update(signed)
            if (!verifier.verify(signature)) return null

            Descriptor(requestId, companionId, issued, expires, host, port, serverPin, caPin)
        } catch (_: Exception) {
            null
        }
    }

    fun normalizeDnsHost(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val host = value.trim().trimEnd('.').lowercase()
        if (host.length !in 7..253 || !host.endsWith(".ts.net")) return null
        val labels = host.split('.')
        if (labels.size < 3 || labels.any { label ->
                label.length !in 1..63 || label.first() == '-' || label.last() == '-' ||
                    label.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' }
            }) return null
        return host
    }

    private fun ByteBuffer.bytes(size: Int): ByteArray {
        if (size < 0 || remaining() < size) throw IllegalArgumentException("Truncated locator.")
        return ByteArray(size).also(::get)
    }

    private fun uuid(bytes: ByteArray): UUID? {
        if (bytes.size != 16) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val value = UUID(buffer.long, buffer.long)
        return value.takeIf { it != UUID(0, 0) }
    }
}
