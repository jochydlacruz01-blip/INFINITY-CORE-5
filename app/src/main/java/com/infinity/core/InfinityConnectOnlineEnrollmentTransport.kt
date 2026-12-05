package com.infinity.core

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

/** HTTPS client for the isolated server-auth-only enrollment listener. It never presents a client certificate. */
internal class InfinityConnectOnlineEnrollmentTransport(
    private val tls: InfinityConnectMtlsTransport = InfinityConnectMtlsTransport(),
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 10_000
) {
    data class Submission(val requestId: String, val androidDeviceId: String, val state: String)
    data class Status(val requestId: String, val androidDeviceId: String, val state: String, val csrSha256: String)

    fun submit(host: String, enrollmentPort: Int, serverPin: String, requestId: String,
        androidDeviceId: String, requestJson: ByteArray): Submission {
        requireCanonicalUuid(requestId, "request ID")
        requireCanonicalUuid(androidDeviceId, "Android device ID")
        require(requestJson.isNotEmpty() && requestJson.size <= InfinityConnectPairingQrV1.MAX_REQUEST_BYTES) {
            "Enrollment request exceeds the 32 KiB limit."
        }
        val response = execute(endpoint(host, enrollmentPort, "/v1/enrollment/requests"),
            serverPin, "POST", requestJson, "application/json", 4 * 1024)
        try {
            val json = JSONObject(response.toString(Charsets.UTF_8))
            return parseSubmissionFields(
                json.getString("requestId"),
                json.getString("deviceId"),
                json.getString("status"),
                requestId,
                androidDeviceId
            )
        } finally { response.fill(0) }
    }

    fun status(host: String, enrollmentPort: Int, serverPin: String, requestId: String,
        androidDeviceId: String): Status {
        requireCanonicalUuid(requestId, "request ID")
        requireCanonicalUuid(androidDeviceId, "Android device ID")
        val response = execute(endpoint(host, enrollmentPort,
            "/v1/enrollment/requests/$requestId?androidDeviceId=$androidDeviceId"),
            serverPin, "GET", null, null, 4 * 1024)
        try {
            val json = JSONObject(response.toString(Charsets.UTF_8))
            return parseStatusFields(
                json.getString("requestId"),
                json.getString("deviceId"),
                json.getString("status"),
                json.getString("csrSha256"),
                requestId,
                androidDeviceId
            )
        } finally { response.fill(0) }
    }

    fun downloadCertificateChain(host: String, enrollmentPort: Int, serverPin: String,
        requestId: String, androidDeviceId: String, csrSha256: String): ByteArray {
        requireCanonicalUuid(requestId, "request ID")
        requireCanonicalUuid(androidDeviceId, "Android device ID")
        require(csrSha256.matches(Regex("[A-Fa-f0-9]{64}"))) { "CSR fingerprint is invalid." }
        return execute(endpoint(host, enrollmentPort,
            "/v1/enrollment/requests/$requestId/certificate?androidDeviceId=$androidDeviceId&csrSha256=$csrSha256"),
            serverPin, "GET", null, null, 64 * 1024)
    }

    private fun execute(endpoint: String, serverPin: String, method: String,
        body: ByteArray?, contentType: String?, maxResponseBytes: Int): ByteArray {
        val url = URL(endpoint)
        require(url.protocol.equals("https", true) && url.userInfo == null && url.ref == null && InfinityConnectPrivateEndpointPolicy.isAllowedHost(url.host)) {
            "Enrollment accepts only HTTPS on a private LAN/VPN endpoint."
        }
        val connection = url.openConnection() as? HttpsURLConnection
            ?: throw IllegalArgumentException("Enrollment endpoint must use HTTPS.")
        try {
            connection.connectTimeout = connectTimeoutMs.coerceIn(1_000, 30_000)
            connection.readTimeout = readTimeoutMs.coerceIn(1_000, 30_000)
            connection.instanceFollowRedirects = false
            connection.sslSocketFactory = tls.createEnrollmentBootstrapTlsContext(serverPin).socketFactory
            connection.requestMethod = method
            connection.setRequestProperty("Accept", if (maxResponseBytes > 4 * 1024) "application/octet-stream" else "application/json")
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", contentType ?: "application/octet-stream")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val code = connection.responseCode
            if (code !in 200..299) {
                val error = connection.errorStream?.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(512)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0 || output.size() + count > 1024) break
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray().toString(Charsets.UTF_8)
                }.orEmpty()
                throw IOException("Windows enrollment returned HTTP $code" + if (error.isBlank()) "" else ": $error")
            }
            val declared = connection.contentLengthLong
            require(declared == -1L || declared in 0..maxResponseBytes.toLong()) {
                "Windows enrollment response exceeds the allowed size."
            }
            return connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= maxResponseBytes) {
                        "Windows enrollment response exceeds the allowed size."
                    }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } finally { connection.disconnect() }
    }

    private fun endpoint(host: String, port: Int, path: String): String {
        require(port in 1024..65535) { "Enrollment listener port is invalid." }
        val clean = host.trim()
        require(clean.isNotEmpty() && clean.none { it.isWhitespace() || it == '/' || it == '@' || it == '?' || it == '#' }) {
            "Windows host contains invalid characters."
        }
        val formatted = if (clean.contains(':') && !clean.startsWith("[")) "[$clean]" else clean
        return "https://$formatted:$port$path"
    }

    private fun requireCanonicalUuid(value: String, label: String) {
        require(runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)) {
            "$label must be a canonical UUID."
        }
    }

    companion object {
        internal fun parseSubmissionFields(
            responseRequestId: String,
            responseDeviceId: String,
            responseStatus: String,
            expectedRequestId: String,
            expectedDeviceId: String
        ): Submission {
            val result = Submission(responseRequestId, responseDeviceId, responseStatus)
            require(result.requestId == expectedRequestId &&
                result.androidDeviceId == expectedDeviceId && result.state == "pending") {
                "Windows returned an enrollment acknowledgement that does not match this request."
            }
            return result
        }

        internal fun parseStatusFields(
            responseRequestId: String,
            responseDeviceId: String,
            responseStatus: String,
            responseCsrSha256: String,
            expectedRequestId: String,
            expectedDeviceId: String
        ): Status {
            val result = Status(responseRequestId, responseDeviceId, responseStatus, responseCsrSha256)
            require(result.requestId == expectedRequestId &&
                result.androidDeviceId == expectedDeviceId &&
                result.state in setOf("pending", "approved", "rejected", "expired") &&
                result.csrSha256.matches(Regex("[A-Fa-f0-9]{64}"))) {
                "Windows returned invalid enrollment status metadata."
            }
            return result
        }
    }
}
