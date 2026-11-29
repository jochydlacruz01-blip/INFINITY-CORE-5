package com.infinity.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityConnectSafeDiagnosticsTest {
    @Test fun failureMessagesNeverExposeExceptionText() {
        val secret = "Bearer secret-token host=private.example password=do-not-log"
        val message = infinityConnectSafeFailure("Conexión", IllegalStateException(secret))
        assertFalse(message.contains(secret))
        assertFalse(message.contains("secret-token"))
        assertFalse(message.contains("private.example"))
        assertFalse(message.contains("password"))
        assertTrue(message.contains("error_interno"))
    }

    @Test fun failureMessagesExposeOnlyStableSafeCategories() {
        assertTrue(infinityConnectSafeFailure("TLS", java.io.IOException("sensitive path")).contains("problema_de_red_o_archivo"))
        assertTrue(infinityConnectSafeFailure("Certificado", java.security.cert.CertificateException("private cert data")).contains("validación_de_certificado_o_tls"))
        assertTrue(infinityConnectSafeFailure("Permiso", SecurityException("private permission detail")).contains("permiso_denegado"))
        assertTrue(infinityConnectSafeFailure("Cancelar", kotlinx.coroutines.CancellationException("secret")).contains("operación_cancelada"))
    }
}
