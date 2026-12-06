package com.infinity.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.interfaces.ECPublicKey
import java.util.Date
import java.util.UUID

/** Verifies V3 QR locators that bind the existing ECDSA pairing root to a separate RSA client CA pin. */
internal object InfinityConnectPairingDescriptorV3 {
    private val magic = "INFCQR03".toByteArray(Charsets.US_ASCII)
    private val domain = "INFINITY-CONNECT-QR-LOCATOR-V3\u0000".toByteArray(Charsets.US_ASCII)
    private const val VERSION = 3
    private const val MAX_BYTES = 1024
    private const val MIN_BYTES = 169

    fun parseAndVerify(
        encoded: ByteArray,
        pairingAuthorityCertificateDer: ByteArray,
        challenge: InfinityConnectPairingChallengeV1.Challenge,
        nowMillis: Long
    ): InfinityConnectPairingDescriptorV2.Descriptor? {
        if (encoded.size !in MIN_BYTES..MAX_BYTES ||
            pairingAuthorityCertificateDer.isEmpty() || pairingAuthorityCertificateDer.size > 64 * 1024 ||
            nowMillis < 0) return null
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
            if (hostLength !in 1..253 || input.remaining() < hostLength + 106) return null
            val hostBytes = input.bytes(hostLength)
            if (hostBytes.any { (it.toInt() and 0xff) !in 0x21..0x7e }) return null
            val host = hostBytes.toString(Charsets.US_ASCII)
            val serverPin = input.bytes(32)
            val pairingPin = input.bytes(32)
            val clientPin = input.bytes(32)
            val unsignedLength = input.position()
            val signatureLength = input.short.toInt() and 0xffff
            if (signatureLength !in 8..104 || input.remaining() != signatureLength) return null
            val signature = input.bytes(signatureLength)

            if (requestId != challenge.requestId || companionId != challenge.companionDeviceId ||
                issued != challenge.issuedAtUnixMs || expires != challenge.expiresAtUnixMs ||
                port !in 1024..65535 || InfinityConnectPairingDescriptorV2.normalizeDnsHost(host) != host ||
                issued < 0 || expires <= issued ||
                expires - issued > InfinityConnectPairingChallengeV1.MAX_LIFETIME_MILLIS ||
                (issued > nowMillis && issued - nowMillis > 30_000L) || nowMillis >= expires ||
                challenge.caSha256.size != 32 || !MessageDigest.isEqual(pairingPin, challenge.caSha256))
                return null

            val certificate = CertificateFactory.getInstance("X.509")
                .generateCertificate(pairingAuthorityCertificateDer.inputStream()) as? java.security.cert.X509Certificate
                ?: return null
            certificate.checkValidity(Date(nowMillis))
            if (certificate.basicConstraints < 0) return null
            val usage = certificate.keyUsage
            if (usage == null || usage.size <= 5 || !usage[5]) return null
            val key = certificate.publicKey as? ECPublicKey ?: return null
            if (key.params.curve.field.fieldSize != 384) return null
            val actualPairingPin = MessageDigest.getInstance("SHA-256")
                .digest(pairingAuthorityCertificateDer)
            if (!MessageDigest.isEqual(actualPairingPin, pairingPin)) return null

            val signed = ByteArray(domain.size + unsignedLength)
            domain.copyInto(signed)
            encoded.copyInto(signed, domain.size, 0, unsignedLength)
            val verifier = Signature.getInstance("SHA384withECDSA")
            verifier.initVerify(key)
            verifier.update(signed)
            if (!verifier.verify(signature)) return null

            InfinityConnectPairingDescriptorV2.Descriptor(
                requestId, companionId, issued, expires, host, port,
                serverPin, pairingPin, clientPin
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun ByteBuffer.bytes(size: Int): ByteArray {
        if (size < 0 || remaining() < size) throw IllegalArgumentException("Truncated V3 locator.")
        return ByteArray(size).also(::get)
    }

    private fun uuid(bytes: ByteArray): UUID? {
        if (bytes.size != 16) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val value = UUID(buffer.long, buffer.long)
        return value.takeIf { it != UUID(0, 0) }
    }
}
