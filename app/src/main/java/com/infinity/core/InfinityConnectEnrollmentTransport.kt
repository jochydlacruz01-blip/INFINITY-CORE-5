package com.infinity.core

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

/**
 * Automated Android -> Windows enrollment over the isolated server-auth-only HTTPS listener.
 * It never sends a client certificate, never touches the mTLS API, and only installs a
 * Windows-issued certificate after an authenticated Approved response.
 */
internal class InfinityConnectEnrollmentTransport(
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 10_000,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val nowMillis: () -> Long = { System.currentTimeMillis() }
) {
    data class Result(val requestId: String, val deviceId: String, val certificateSha256: String)

    fun enroll(
        context: Context,
        enrollmentBaseUrl: String,
        serverCertificateSha256: String,
        caCertificateDer: ByteArray,
        caSha256: String,
        challengePayload: ByteArray,
        deviceId: String,
        companionDeviceId: String,
        keyAlias: String,
        clientCaSha256: String = caSha256
    ): Result {
        require(InfinityConnectIdentityKeyStore.isValidAlias(keyAlias))
        require(deviceId.matches(Regex(UUID_PATTERN)) && canonicalUuid(deviceId))
        require(companionDeviceId.matches(Regex(UUID_PATTERN)) && canonicalUuid(companionDeviceId))
        require(caCertificateDer.isNotEmpty() && caCertificateDer.size <= MAX_CA_BYTES)
        require(challengePayload.isNotEmpty() && challengePayload.size <= InfinityConnectPairingChallengeV1.MAX_PAYLOAD_BYTES)
        val normalizedCaPin = normalizePin(caSha256)
            ?: throw IllegalArgumentException("El fingerprint SHA-256 de la CA de emparejamiento no es válido.")
        val normalizedClientCaPin = normalizePin(clientCaSha256)
            ?: throw IllegalArgumentException("El fingerprint SHA-256 de la CA cliente no es válido.")
        val challenge = InfinityConnectPairingChallengeV1.parse(challengePayload)
            ?: throw IllegalArgumentException("El desafío de emparejamiento no tiene un formato válido.")
        require(MessageDigest.isEqual(challenge.caSha256, hexToBytes(normalizedCaPin))) {
            "El desafío no corresponde a la CA seleccionada."
        }
        require(InfinityConnectPairingChallengeV1.verify(
            challenge, caCertificateDer, UUID.fromString(companionDeviceId), nowMillis()
        )) { "La firma, vigencia o confianza del desafío Windows no es válida." }

        val base = validateBaseUrl(enrollmentBaseUrl)
        val tls = InfinityConnectMtlsTransport().createEnrollmentTls13Context(serverCertificateSha256)
        val identity = InfinityConnectIdentityKeyStore()
        identity.getOrCreate(keyAlias)
        val csr = identity.createCertificateSigningRequest(keyAlias, deviceId)
        val proofInput = InfinityConnectEnrollmentProofV1.signatureInput(
            challenge, UUID.fromString(deviceId), csr
        )
        val proof = identity.signEnrollmentProofTranscript(keyAlias, proofInput)
        val requestBody = JSONObject()
            .put("challenge", JSONObject(challengePayload.toString(Charsets.UTF_8)))
            .put("deviceId", deviceId)
            .put("csrDer", Base64.encodeToString(csr, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            .put("proofSignature", Base64.encodeToString(proof, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            .toString().toByteArray(Charsets.UTF_8)
        require(requestBody.size <= MAX_SUBMISSION_BYTES) { "La solicitud de enrolamiento supera 32 KiB." }

        // Commit the encrypted checkpoint before the first network side effect.
        val checkpointStore = InfinityConnectPendingEnrollmentStore(context.applicationContext)
        var checkpoint = InfinityConnectPendingEnrollment(
            requestId = challenge.requestId.toString(),
            deviceId = deviceId,
            csrSha256 = sha256Hex(csr),
            companionDeviceId = companionDeviceId,
            expiresAtEpochMillis = nowMillis() + MAX_PENDING_SECONDS * 1_000L,
            challengeExpiresAtEpochMillis = challenge.expiresAtUnixMs,
            enrollmentBaseUrl = base.toExternalForm().trimEnd('/'),
            serverCertificateSha256 = normalizePin(serverCertificateSha256)
                ?: throw IllegalArgumentException("El fingerprint SHA-256 del servidor no es válido."),
            caSha256 = normalizedCaPin,
            stage = InfinityConnectPendingEnrollment.Stage.SUBMITTING,
            clientKeyAlias = keyAlias,
            clientCaSha256 = normalizedClientCaPin,
            hasSeparateClientCa = !normalizedClientCaPin.equals(normalizedCaPin, ignoreCase = true)
        )
        require(checkpointStore.save(checkpoint, requestBody)) {
            "No se pudo guardar de forma cifrada la solicitud pendiente; no se enviará por red."
        }
        // Arm recovery before networking; the foreground flow has up to 30 minutes.
        InfinityConnectEnrollmentResumeWorker.scheduleIfPending(
            context.applicationContext,
            initialDelayMillis = 31L * 60L * 1_000L
        )

        try {
            val submit = open(base, "/v1/enrollment/requests", tls)
            val accepted = try {
                submit.requestMethod = "POST"
                submit.doOutput = true
                submit.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                submit.setRequestProperty("Accept", "application/json")
                submit.setFixedLengthStreamingMode(requestBody.size)
                submit.outputStream.use { it.write(requestBody) }
                when (val code = submit.responseCode) {
                    202 -> JSONObject(readBounded(submit, MAX_JSON_RESPONSE).toString(Charsets.UTF_8))
                    // HTTP 409 is not proof of acceptance: the server also uses it for
                    // replay/limit conflicts. Treat it only as a lookup hint. The status
                    // GET below must prove the exact requestId, deviceId and CSR digest
                    // before this checkpoint can be treated as pending.
                    409 -> null
                    else -> throw IllegalStateException(
                        "Windows no aceptó el enrolamiento (HTTP $code)."
                    )
                }
            } finally { submit.disconnect() }

            val requestId = challenge.requestId.toString()
            if (accepted != null) {
                require(canonicalUuid(accepted.getString("requestId")) &&
                    accepted.getString("requestId") == requestId) {
                    "Windows devolvió un identificador de solicitud distinto al desafío."
                }
                require(accepted.getString("status") == "pending")
            }
            val expectedCsrHash = sha256Hex(csr)
            val expiresAt = accepted?.let {
                java.time.Instant.parse(it.getString("expiresAtUtc"))
            } ?: java.time.Instant.ofEpochMilli(checkpoint.expiresAtEpochMillis)
            if (accepted != null) {
                require(expiresAt.isAfter(java.time.Instant.now()) &&
                    expiresAt.isBefore(java.time.Instant.now().plusSeconds(MAX_PENDING_SECONDS + 60))) {
                    "Windows devolvió una expiración de solicitud inválida."
                }
            }

            checkpoint = checkpoint.copy(
                expiresAtEpochMillis = expiresAt.toEpochMilli(),
                stage = InfinityConnectPendingEnrollment.Stage.PENDING
            )
            require(checkpointStore.updatePreservingEncryptedSubmission(checkpoint)) {
                "No se pudo actualizar el checkpoint de enrolamiento aceptado."
            }

            val pollingDeadline = minOf(expiresAt, java.time.Instant.now().plusSeconds(MAX_POLL_SECONDS))
            while (java.time.Instant.now().isBefore(pollingDeadline)) {
                sleep(POLL_INTERVAL_MS)
                val statusConnection = open(base, "/v1/enrollment/requests/$requestId", tls)
                val status = try {
                    statusConnection.requestMethod = "GET"
                    statusConnection.setRequestProperty("Accept", "application/json")
                    require(statusConnection.responseCode == 200) {
                        "No se pudo consultar el estado del enrolamiento (HTTP ${statusConnection.responseCode})."
                    }
                    JSONObject(readBounded(statusConnection, MAX_JSON_RESPONSE).toString(Charsets.UTF_8))
                } finally { statusConnection.disconnect() }

                require(status.getString("requestId") == requestId &&
                    status.getString("deviceId") == deviceId &&
                    status.getString("csrSha256").equals(expectedCsrHash, ignoreCase = true)) {
                    "La respuesta de estado no coincide con la identidad y CSR enviados."
                }
                when (status.getString("status")) {
                    "pending" -> Unit
                    "rejected" -> {
                        checkpointStore.clear()
                        throw SecurityException("El administrador de Windows rechazó el enrolamiento.")
                    }
                    "expired" -> {
                        checkpointStore.clear()
                        throw SecurityException("La solicitud de enrolamiento expiró.")
                    }
                    "approved" -> {
                        val certificateConnection = open(
                            base, "/v1/enrollment/requests/$requestId/certificate", tls
                        )
                        val chain = try {
                            certificateConnection.requestMethod = "GET"
                            certificateConnection.setRequestProperty("Accept", "application/pkix-cert")
                            require(certificateConnection.responseCode == 200) {
                                "Windows aprobó la solicitud, pero no entregó la cadena de certificados."
                            }
                            readBounded(certificateConnection, MAX_CERTIFICATE_CHAIN_BYTES)
                        } finally { certificateConnection.disconnect() }

                        try {
                            InfinityConnectClientCertificateInstaller().install(
                                keyAlias, chain, normalizedClientCaPin
                            )
                            val leaf = java.security.cert.CertificateFactory.getInstance("X.509")
                                .generateCertificates(chain.inputStream()).first()
                            val fingerprint = sha256Hex(leaf.encoded)
                            checkpointStore.clear()
                            return Result(requestId, deviceId, fingerprint)
                        } finally { chain.fill(0) }
                    }
                    else -> throw SecurityException("Windows devolvió un estado de enrolamiento desconocido.")
                }
            }
            throw java.util.concurrent.TimeoutException("La solicitud sigue pendiente en Windows. Vuelve a consultar su estado o inicia un nuevo enrolamiento si expiró.")
        } finally {
            csr.fill(0)
            proofInput.fill(0)
            proof.fill(0)
            requestBody.fill(0)
        }
    }

    private fun open(base: URL, path: String, tls: javax.net.ssl.SSLContext): HttpsURLConnection {
        val url = URL(base, path)
        require(url.protocol == "https" && url.host == base.host && url.port == base.port &&
            url.userInfo == null && url.query == null && url.ref == null &&
            url.path.startsWith("/v1/enrollment/")) {
            "La ruta solicitada está fuera del listener de enrolamiento."
        }
        val connection = url.openConnection() as? HttpsURLConnection
            ?: throw IllegalArgumentException("El enrolamiento requiere HTTPS.")
        connection.connectTimeout = connectTimeoutMs.coerceIn(1_000, MAX_TIMEOUT_MS)
        connection.readTimeout = readTimeoutMs.coerceIn(1_000, MAX_TIMEOUT_MS)
        connection.instanceFollowRedirects = false
        connection.sslSocketFactory = tls.socketFactory
        return connection
    }

    private fun validateBaseUrl(value: String): URL {
        val url = URL(value.trimEnd('/') + "/")
        require(url.protocol.equals("https", true) && url.host.isNotBlank() &&
            url.userInfo == null && url.query == null && url.ref == null &&
            InfinityConnectPrivateEndpointPolicy.isAllowedHost(url.host)) {
            "Solo se permite una dirección HTTPS privada/LAN/VPN para enrolamiento."
        }
        val effectivePort = if (url.port == -1) url.defaultPort else url.port
        require(effectivePort in 1..65535)
        return url
    }

    private fun readBounded(connection: HttpsURLConnection, maximum: Int): ByteArray {
        val input = if (connection.responseCode in 200..299) connection.inputStream
            else connection.errorStream ?: throw IllegalStateException("Respuesta HTTPS sin cuerpo.")
        return input.use {
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(2048)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                require(output.size() + count <= maximum) { "La respuesta del servidor supera el límite permitido." }
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    }

    private fun canonicalUuid(value: String): Boolean =
        runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)

    private fun normalizePin(value: String): String? {
        val normalized = value.replace(":", "").replace(" ", "").uppercase()
        return normalized.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'A'..'F' } }
    }

    private fun hexToBytes(value: String): ByteArray =
        value.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun sha256Hex(value: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(value)
            .joinToString("") { "%02X".format(it) }

    companion object {
        private const val MAX_CA_BYTES = 64 * 1024
        private const val MAX_SUBMISSION_BYTES = 32 * 1024
        private const val MAX_JSON_RESPONSE = 8 * 1024
        private const val MAX_CERTIFICATE_CHAIN_BYTES = 64 * 1024
        private const val MAX_TIMEOUT_MS = 30_000
        private const val POLL_INTERVAL_MS = 3_000L
        private const val MAX_PENDING_SECONDS = 24 * 60 * 60L
        private const val MAX_POLL_SECONDS = 30 * 60L
        private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    }
}
