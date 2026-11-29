package com.infinity.core

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.security.interfaces.ECKey
import java.security.interfaces.RSAKey
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date

/**
 * Strict certificate checks shared by CONNECT enrollment and transport.
 * This helper does not establish TLS and must only supplement PKIX path validation.
 */
internal object InfinityConnectCertificateTrust {
    const val SERVER_AUTH_EKU = "1.3.6.1.5.5.7.3.1"
    const val CLIENT_AUTH_EKU = "1.3.6.1.5.5.7.3.2"

    enum class Purpose { SERVER, CLIENT }

    data class Verification(val trusted: Boolean, val reason: String)

    fun parseDer(encoded: ByteArray): X509Certificate? {
        if (encoded.isEmpty() || encoded.size > MAX_CERTIFICATE_BYTES) return null
        return runCatching {
            val factory = CertificateFactory.getInstance("X.509")
            val input = ByteArrayInputStream(encoded)
            val certificate = factory.generateCertificate(input) as? X509Certificate ?: return null
            if (input.available() != 0) return null
            certificate
        }.getOrNull()
    }

    fun sha256Fingerprint(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02X".format(it) }

    /**
     * Accepts only a user-pinned, currently valid, self-signed CA certificate suitable
     * as a private TLS trust anchor. This does not by itself authenticate a server.
     */
    fun verifyPrivateServerCa(
        certificate: X509Certificate,
        expectedSha256: String,
        now: Date = Date()
    ): Verification {
        val normalizedPin = InfinityConnectPairing.normalizeSha256Fingerprint(expectedSha256)
            ?: return Verification(false, "pin.malformed")
        val actualPin = runCatching { sha256Fingerprint(certificate) }.getOrNull()
            ?: return Verification(false, "certificate.encoding")
        if (!InfinityConnectPairing.matchesCertificateFingerprint(normalizedPin, actualPin)) {
            return Verification(false, "pin.mismatch")
        }
        if (runCatching { certificate.checkValidity(now) }.isFailure) {
            return Verification(false, "certificate.expired_or_not_yet_valid")
        }
        if (certificate.basicConstraints < 0) {
            return Verification(false, "ca.basic_constraints.required")
        }
        val keyUsage = certificate.keyUsage
            ?: return Verification(false, "ca.key_usage.required")
        if (keyUsage.size <= KEY_CERT_SIGN_BIT || !keyUsage[KEY_CERT_SIGN_BIT]) {
            return Verification(false, "ca.key_usage.no_key_cert_sign")
        }
        if (certificate.subjectX500Principal != certificate.issuerX500Principal) {
            return Verification(false, "ca.self_issued_required")
        }
        if (runCatching { certificate.verify(certificate.publicKey) }.isFailure) {
            return Verification(false, "ca.self_signature.invalid")
        }
        val publicKey = certificate.publicKey
        val strongKey = when (publicKey) {
            is RSAKey -> publicKey.modulus.bitLength() >= 2048
            is ECKey -> publicKey.params.order.bitLength() >= 256
            else -> false
        }
        if (!strongKey) return Verification(false, "ca.public_key.too_weak_or_unsupported")
        if (certificate.sigAlgOID in WEAK_SIGNATURE_OIDS) {
            return Verification(false, "ca.signature_algorithm.weak")
        }
        return Verification(true, "trusted_ca")
    }

    fun verify(
        certificate: X509Certificate,
        expectedSha256: String,
        purpose: Purpose,
        now: Date = Date()
    ): Verification {
        val normalizedPin = InfinityConnectPairing.normalizeSha256Fingerprint(expectedSha256)
            ?: return Verification(false, "pin.malformed")
        val actualPin = runCatching { sha256Fingerprint(certificate) }.getOrNull()
            ?: return Verification(false, "certificate.encoding")
        if (!InfinityConnectPairing.matchesCertificateFingerprint(normalizedPin, actualPin)) {
            return Verification(false, "pin.mismatch")
        }
        if (runCatching { certificate.checkValidity(now) }.isFailure) {
            return Verification(false, "certificate.expired_or_not_yet_valid")
        }
        val requiredEku = when (purpose) {
            Purpose.SERVER -> SERVER_AUTH_EKU
            Purpose.CLIENT -> CLIENT_AUTH_EKU
        }
        val eku = runCatching { certificate.extendedKeyUsage }.getOrNull()
            ?: return Verification(false, "certificate.eku.missing_or_invalid")
        if (requiredEku !in eku) return Verification(false, "certificate.eku.wrong_purpose")
        val leafKeyUsage = certificate.keyUsage
        if (leafKeyUsage != null && (leafKeyUsage.isEmpty() || !leafKeyUsage[0])) {
            return Verification(false, "certificate.key_usage.no_digital_signature")
        }
        return Verification(true, "trusted")
    }

    private const val MAX_CERTIFICATE_BYTES = 64 * 1024
    private const val KEY_CERT_SIGN_BIT = 5
    private val WEAK_SIGNATURE_OIDS = setOf(
        "1.2.840.113549.1.1.4", // md5WithRSAEncryption
        "1.2.840.113549.1.1.5", // sha1WithRSAEncryption
        "1.2.840.10040.4.3",    // dsaWithSha1
        "1.2.840.10045.4.1"     // ecdsaWithSHA1
    )
}
