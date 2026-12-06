package com.infinity.core

import java.security.MessageDigest
import java.util.Base64
import java.util.UUID

/** QR bootstrap and signed Android enrollment-request package. V1 remains readable; V2 adds a signed private locator. */
internal object InfinityConnectPairingQrV1 {
    data class Envelope(
        val challenge: InfinityConnectPairingChallengeV1.Challenge,
        val challengeJson: ByteArray,
        val caCertificateDer: ByteArray,
        val connectionDescriptor: InfinityConnectPairingDescriptorV2.Descriptor? = null
    )

    fun parseQrPayload(payload: String): Envelope? {
        if (payload.isEmpty() || payload.length > 96 * 1024 ||
            payload.count { it == '\n' } !in 1..2 || payload.contains('\r')) return null
        val parts = payload.split('\n')
        if (parts.size !in 2..3 || parts.any { it.isEmpty() }) return null
        val challengeJson = parts[0].toByteArray(Charsets.UTF_8)
        val caText = parts[1]
        if (caText.length > 90 * 1024 ||
            caText.any { it !in 'A'..'Z' && it !in 'a'..'z' && it !in '0'..'9' && it != '-' && it != '_' }) return null
        val caDer = runCatching { Base64.getUrlDecoder().decode(caText) }.getOrNull() ?: return null
        if (caDer.isEmpty() || caDer.size > 64 * 1024 ||
            Base64.getUrlEncoder().withoutPadding().encodeToString(caDer) != caText) return null
        val challenge = InfinityConnectPairingChallengeV1.parse(challengeJson) ?: return null
        val descriptor = if (parts.size == 3) {
            val locatorText = parts[2]
            if (locatorText.isEmpty() || locatorText.length > 1400 ||
                locatorText.any { it !in 'A'..'Z' && it !in 'a'..'z' && it !in '0'..'9' && it != '-' && it != '_' }) return null
            val locator = runCatching { Base64.getUrlDecoder().decode(locatorText) }.getOrNull() ?: return null
            if (locator.size > 1024 ||
                Base64.getUrlEncoder().withoutPadding().encodeToString(locator) != locatorText) return null
            val verified = if (locator.size >= 8 &&
                locator.copyOfRange(0, 8).contentEquals("INFCQR03".toByteArray(Charsets.US_ASCII))) {
                InfinityConnectPairingDescriptorV3.parseAndVerify(
                    locator, caDer, challenge, System.currentTimeMillis()
                )
            } else {
                InfinityConnectPairingDescriptorV2.parseAndVerify(
                    locator, caDer, challenge, System.currentTimeMillis()
                )
            } ?: return null
            if (!InfinityConnectPairingChallengeV1.verify(
                    challenge, caDer, challenge.companionDeviceId, System.currentTimeMillis()
                )) return null
            verified
        } else null
        return Envelope(challenge, challengeJson, caDer, descriptor)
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
