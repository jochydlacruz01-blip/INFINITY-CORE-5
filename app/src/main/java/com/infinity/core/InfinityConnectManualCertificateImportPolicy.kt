package com.infinity.core

import java.security.MessageDigest

/**
 * Resolves the client CA only for the exact in-memory request created after a signed QR
 * was verified. QR expiry limits bootstrap/replay; it must not invalidate a request that
 * Windows has already approved while the user completes an offline certificate import.
 */
internal object InfinityConnectManualCertificateImportPolicy {
    fun authenticatedClientCaPin(
        envelope: InfinityConnectPairingQrV1.Envelope,
        requestIsInMemory: Boolean,
        activeRequestId: String,
        activeRequestDeviceId: String,
        currentDeviceId: String,
        activeChallengeSha256: String
    ): String? {
        val challenge = envelope.challenge
        if (!requestIsInMemory ||
            activeRequestId != challenge.requestId.toString() ||
            activeRequestDeviceId != currentDeviceId ||
            activeRequestDeviceId.isBlank() ||
            activeChallengeSha256 != sha256Hex(envelope.challengeJson)
        ) return null

        val descriptor = envelope.connectionDescriptor
        if (descriptor != null &&
            (descriptor.requestId != challenge.requestId ||
                descriptor.companionDeviceId != challenge.companionDeviceId)
        ) return null

        val pin = descriptor?.clientAuthoritySha256 ?: challenge.caSha256
        if (pin.size != 32) return null
        return pin.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
}
