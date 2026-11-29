package com.infinity.core

import android.content.Context
import android.util.Base64
import java.security.cert.X509Certificate

/**
 * Stores only the public TLS root certificate and its independently confirmed SHA-256 pin.
 * Private keys are never imported or stored by this class.
 */
internal class InfinityConnectServerCaStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): X509Certificate? {
        val encoded = prefs.getString(KEY_CERTIFICATE_DER, null) ?: return null
        val pin = prefs.getString(KEY_CERTIFICATE_PIN, null) ?: return null
        val der = runCatching { Base64.decode(encoded, Base64.NO_WRAP) }.getOrNull() ?: return null
        return try {
            val certificate = InfinityConnectCertificateTrust.parseDer(der) ?: return null
            certificate.takeIf {
                InfinityConnectCertificateTrust.verifyPrivateServerCa(it, pin).trusted
            }
        } finally {
            der.fill(0)
        }
    }

    fun save(certificateDer: ByteArray, confirmedSha256: String) {
        require(certificateDer.size in 1..MAX_CERTIFICATE_BYTES) {
            "El certificado CA TLS está vacío o supera 64 KiB."
        }
        val certificate = requireNotNull(InfinityConnectCertificateTrust.parseDer(certificateDer)) {
            "El archivo no contiene un certificado X.509 DER válido."
        }
        val verification = InfinityConnectCertificateTrust.verifyPrivateServerCa(
            certificate,
            confirmedSha256
        )
        require(verification.trusted) {
            "La CA TLS privada no superó la verificación: ${verification.reason}."
        }
        val normalizedPin = requireNotNull(
            InfinityConnectPairing.normalizeSha256Fingerprint(confirmedSha256)
        )
        val encoded = Base64.encodeToString(certificate.encoded, Base64.NO_WRAP)
        check(prefs.edit()
            .putString(KEY_CERTIFICATE_DER, encoded)
            .putString(KEY_CERTIFICATE_PIN, normalizedPin)
            .commit()) {
            "No se pudo guardar la CA TLS privada en el almacenamiento de la aplicación."
        }
    }

    fun clear() {
        check(prefs.edit().remove(KEY_CERTIFICATE_DER).remove(KEY_CERTIFICATE_PIN).commit()) {
            "No se pudo eliminar la CA TLS privada guardada."
        }
    }

    companion object {
        private const val PREFS_NAME = "infinity_connect_server_ca"
        private const val KEY_CERTIFICATE_DER = "server_ca_der"
        private const val KEY_CERTIFICATE_PIN = "server_ca_sha256"
        private const val MAX_CERTIFICATE_BYTES = 64 * 1024
    }
}
