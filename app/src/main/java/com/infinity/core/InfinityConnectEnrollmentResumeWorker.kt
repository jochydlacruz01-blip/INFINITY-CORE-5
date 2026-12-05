package com.infinity.core

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.time.Instant
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException
import org.json.JSONObject

/**
 * Resumes the exact encrypted CONNECT request after process death or a connectivity interruption.
 * WorkManager is the only automatic retry trigger; no private key material leaves Android Keystore.
 */
internal class InfinityConnectEnrollmentResumeWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val store = InfinityConnectPendingEnrollmentStore(applicationContext)
        val record = store.load() ?: return Result.success()
        val body = store.loadSubmission(record) ?: return Result.failure()
        try {
            if (record.expiresAtEpochMillis <= System.currentTimeMillis()) {
                store.clear()
                return Result.failure()
            }
            val tls = InfinityConnectMtlsTransport()
                .createEnrollmentTls13Context(record.serverCertificateSha256)
            if (record.stage == InfinityConnectPendingEnrollment.Stage.SUBMITTING) {
                val submit = open(record.enrollmentBaseUrl, "/v1/enrollment/requests", tls)
                try {
                    submit.requestMethod = "POST"
                    submit.doOutput = true
                    submit.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    submit.setRequestProperty("Accept", "application/json")
                    submit.setFixedLengthStreamingMode(body.size)
                    submit.outputStream.use { it.write(body) }
                    val code = submit.responseCode
                    if (code >= 500) throw IOException("Windows enrollment listener returned HTTP $code.")
                    val updated = when (code) {
                        202 -> {
                            val accepted = JSONObject(readBounded(submit, MAX_JSON_BYTES).toString(Charsets.UTF_8))
                            if (accepted.optString("requestId") != record.requestId ||
                                accepted.optString("status") != "pending") return Result.failure()
                            val expiry = runCatching {
                                Instant.parse(accepted.getString("expiresAtUtc")).toEpochMilli()
                            }.getOrNull() ?: return Result.failure()
                            record.copy(
                                expiresAtEpochMillis = expiry,
                                stage = InfinityConnectPendingEnrollment.Stage.PENDING
                            )
                        }
                        // HTTP 409 is ambiguous (replay or enrollment-limit conflict),
                        // not an acceptance signal. Continue only to the status GET below;
                        // its requestId/deviceId/CSR digest binding must match this exact
                        // encrypted checkpoint or recovery fails closed.
                        409 -> record.copy(stage = InfinityConnectPendingEnrollment.Stage.PENDING)
                        else -> return Result.failure()
                    }
                    if (!store.updatePreservingEncryptedSubmission(updated)) return Result.failure()
                } finally {
                    submit.disconnect()
                }
            }
            val statusConnection = open(
                record.enrollmentBaseUrl,
                "/v1/enrollment/requests/${record.requestId}",
                tls
            )
            val status = try {
                statusConnection.requestMethod = "GET"
                statusConnection.setRequestProperty("Accept", "application/json")
                val code = statusConnection.responseCode
                if (code >= 500) throw IOException("Windows enrollment status returned HTTP $code.")
                if (code != 200) return Result.failure()
                JSONObject(readBounded(statusConnection, MAX_JSON_BYTES).toString(Charsets.UTF_8))
            } finally {
                statusConnection.disconnect()
            }
            if (status.optString("requestId") != record.requestId ||
                status.optString("deviceId") != record.deviceId ||
                !status.optString("csrSha256").equals(record.csrSha256, ignoreCase = true)) {
                return Result.failure()
            }
            when (status.optString("status")) {
                "pending" -> return Result.retry()
                "rejected", "expired" -> {
                    store.clear()
                    return Result.failure()
                }
                "approved" -> {
                    val certificate = open(
                        record.enrollmentBaseUrl,
                        "/v1/enrollment/requests/${record.requestId}/certificate",
                        tls
                    )
                    val chain = try {
                        certificate.requestMethod = "GET"
                        certificate.setRequestProperty("Accept", "application/pkix-cert")
                        val code = certificate.responseCode
                        if (code >= 500) throw IOException("Windows certificate endpoint returned HTTP $code.")
                        if (code != 200) return Result.failure()
                        readBounded(certificate, MAX_CERTIFICATE_BYTES)
                    } finally {
                        certificate.disconnect()
                    }
                    try {
                        InfinityConnectClientCertificateInstaller().install(
                            record.clientKeyAlias, chain, record.caSha256
                        )
                    } finally {
                        chain.fill(0)
                    }
                    store.clear()
                    return Result.success()
                }
                else -> return Result.failure()
            }
        } catch (e: SSLException) {
            // Trust, hostname and TLS failures are security failures, never transient retries.
            return Result.failure()
        } catch (e: java.security.cert.CertificateException) {
            return Result.failure()
        } catch (e: SecurityException) {
            return Result.failure()
        } catch (e: IllegalArgumentException) {
            return Result.failure()
        } catch (e: IllegalStateException) {
            return Result.failure()
        } catch (e: SocketTimeoutException) {
            return Result.retry()
        } catch (e: UnknownHostException) {
            return Result.retry()
        } catch (e: ConnectException) {
            return Result.retry()
        } catch (e: SocketException) {
            return Result.retry()
        } catch (e: IOException) {
            return Result.retry()
        } finally {
            body.fill(0)
        }
    }

    private fun open(base: String, path: String, tls: javax.net.ssl.SSLContext): HttpsURLConnection {
        val root = URL(base.trimEnd('/') + "/")
        val url = URL(root, path)
        require(url.protocol == "https" && url.host == root.host && url.port == root.port &&
            url.userInfo == null && url.query == null && url.ref == null &&
            url.path.startsWith("/v1/enrollment/")) {
            "Resume URL is outside the isolated enrollment listener."
        }
        return (url.openConnection() as? HttpsURLConnection
            ?: throw IllegalArgumentException("Enrollment requires HTTPS.")).apply {
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            instanceFollowRedirects = false
            sslSocketFactory = tls.socketFactory
        }
    }

    private fun readBounded(connection: HttpsURLConnection, max: Int): ByteArray {
        val input = if (connection.responseCode in 200..299) connection.inputStream
            else connection.errorStream ?: throw IOException("Empty HTTPS error response.")
        return input.use {
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(2048)
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                if (output.size() + count > max) throw IllegalArgumentException("Enrollment response exceeds size limit.")
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        }
    }

    companion object {
        private const val UNIQUE_WORK = "infinity-connect-enrollment-resume-v1"
        private const val TIMEOUT_MS = 15_000
        private const val MAX_JSON_BYTES = 8 * 1024
        private const val MAX_CERTIFICATE_BYTES = 64 * 1024

        fun scheduleIfPending(
            context: Context,
            initialDelayMillis: Long = 0L,
            replaceExisting: Boolean = false
        ) {
            // The encrypted checkpoint is the durable source of truth. A scheduler
            // initialization/database failure must never abort the foreground POST
            // after that checkpoint has been committed; a later panel entry can retry.
            try {
                val store = InfinityConnectPendingEnrollmentStore(context.applicationContext)
                val record = store.load() ?: return
                if (!store.hasEncryptedSubmission()) return
                if (record.expiresAtEpochMillis <= System.currentTimeMillis()) {
                    store.clear()
                    return
                }
                val request = OneTimeWorkRequestBuilder<InfinityConnectEnrollmentResumeWorker>()
                    .setConstraints(
                        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                    )
                    .setInitialDelay(initialDelayMillis.coerceAtLeast(0L), java.util.concurrent.TimeUnit.MILLISECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                WorkManager.getInstance(context.applicationContext)
                    .enqueueUniqueWork(
                        UNIQUE_WORK,
                        if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                        request
                    )
            } catch (error: Exception) {
                android.util.Log.w("InfinityConnectResume", "Unable to schedule encrypted enrollment recovery; checkpoint remains available.", error)
            }
        }
    }
}
