package com.infinity.core

import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** QR bootstrap and signed Android enrollment-request package. The QR contains no network listener URL. */
internal object InfinityConnectPairingQrV1 {
    data class Envelope(
        val challenge: InfinityConnectPairingChallengeV1.Challenge,
        val challengeJson: ByteArray,
        val caCertificateDer: ByteArray
    )

    fun parseQrPayload(payload: String): Envelope? {
        if (payload.isEmpty() || payload.length > 96 * 1024 || payload.count { it == '\n' } != 1 ||
            payload.contains('\r')) return null
        val separator = payload.indexOf('\n')
        if (separator !in 1 until payload.lastIndex) return null
        val challengeJson = payload.substring(0, separator).toByteArray(Charsets.UTF_8)
        val caText = payload.substring(separator + 1)
        if (caText.isEmpty() || caText.length > 90 * 1024 ||
            caText.any { it !in 'A'..'Z' && it !in 'a'..'z' && it !in '0'..'9' && it != '-' && it != '_' }) return null
        val caDer = runCatching { Base64.getUrlDecoder().decode(caText) }.getOrNull() ?: return null
        if (caDer.isEmpty() || caDer.size > 64 * 1024 ||
            Base64.getUrlEncoder().withoutPadding().encodeToString(caDer) != caText) return null
        val challenge = InfinityConnectPairingChallengeV1.parse(challengeJson) ?: return null
        return Envelope(challenge, challengeJson, caDer)
    }

    fun createRequestPackage(
        envelope: Envelope,
        androidDeviceId: String,
        csrDer: ByteArray,
        proofSignature: ByteArray
    ): ByteArray {
        val deviceId = UUID.fromString(androidDeviceId)
        require(deviceId != UUID(0, 0) && deviceId.toString() == androidDeviceId) {
            "Android device ID must be a canonical non-empty UUID."
        }
        require(csrDer.isNotEmpty() && csrDer.size <= 16 * 1024) {
            "CSR is empty or exceeds 16 KiB."
        }
        require(proofSignature.size in 8..104) { "Enrollment proof signature is malformed." }
        val challengeText = envelope.challengeJson.toString(Charsets.UTF_8)
        require(InfinityConnectPairingChallengeV1.parse(envelope.challengeJson) != null) {
            "Signed Windows challenge is malformed."
        }
        val csr = Base64.getUrlEncoder().withoutPadding().encodeToString(csrDer)
        val proof = Base64.getUrlEncoder().withoutPadding().encodeToString(proofSignature)
        val json = """{"protocolVersion":1,"challenge":$challengeText,"androidDeviceId":"$androidDeviceId","csrDer":"$csr","proofSignature":"$proof"}"""
        val bytes = json.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_REQUEST_BYTES) { "Pairing request exceeds the 32 KiB limit." }
        return bytes
    }

    fun sha256Fingerprint(encoded: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(encoded)
            .joinToString("") { "%02X".format(it.toInt() and 0xFF) }

    const val MAX_REQUEST_BYTES = 32 * 1024
}
