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
        val record = store.load(allowExpiredCheckpoint = true) ?: run {
            // load() may discover corrupt/incomplete metadata and attempt to clear it.
            // Do not report success until that cleanup is durably committed.
            return if (store.clear()) Result.success() else Result.retry()
        }
        val body = store.loadSubmission(record, allowExpiredCheckpoint = true) ?: run {
            // A missing encrypted body cannot be safely resubmitted. Surface a terminal
            // state instead of leaving an invisible checkpoint that is retried forever.
            if (!persistEnrollmentUiState("expired")) return Result.retry()
            if (!store.clear()) return Result.retry()
            return Result.failure()
        }
        try {
            if (infinityEnrollmentCheckpointExpired(record.expiresAtEpochMillis, System.currentTimeMillis())) {
                if (!persistEnrollmentUiState("expired")) return Result.retry()
                if (!store.clear()) return Result.retry()
                return Result.failure()
            }
            val tls = InfinityConnectMtlsTransport()
                .createEnrollmentTls13Context(record.serverCertificateSha256)
            // The current Companion listener consumes a signed challenge exactly once.
            // Check durable server state before attempting POST so a lost response never
            // causes a replay to be mistaken for a new enrollment.
            var status = readStatus(record, tls)
            if (infinityEnrollmentPendingRecordMissing(record.stage, serverRequestFound = status != null)) {
                // PENDING means Windows had previously accepted this exact request.
                // A definitive 404 now means its durable record is gone; never resubmit
                // the one-time challenge or retry this missing record for 24 hours.
                if (!persistEnrollmentUiState("expired")) return Result.retry()
                if (!store.clear()) return Result.retry()
                return Result.failure()
            }
            if (infinityEnrollmentSubmissionExpiredWithoutServerRecord(
                    record.stage,
                    serverRequestFound = status != null,
                    challengeExpiresAtEpochMillis = record.challengeExpiresAtEpochMillis,
                    nowMillis = System.currentTimeMillis()
                )) {
                // A 404 means Windows never durably accepted this request. Once its signed
                // one-time challenge expires, it cannot be submitted again; finish the
                // checkpoint instead of retrying invisibly for the full 24-hour lifetime.
                if (!persistEnrollmentUiState("expired")) return Result.retry()
                if (!store.clear()) return Result.retry()
                return Result.failure()
            }
            if (infinityMaySubmitEnrollmentChallenge(
                    record.stage,
                    serverRequestFound = status != null,
                    challengeExpiresAtEpochMillis = record.challengeExpiresAtEpochMillis,
                    nowMillis = System.currentTimeMillis()
                )) {
                val submit = open(record.enrollmentBaseUrl, "/v1/enrollment/requests", tls)
                try {
                    submit.requestMethod = "POST"
                    submit.doOutput = true
                    submit.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    submit.setRequestProperty("Accept", "application/json")
                    submit.setFixedLengthStreamingMode(body.size)
                    submit.outputStream.use { it.write(body) }
                    val code = submit.responseCode
                    when {
                        code == 202 -> {
                            val accepted = JSONObject(readBounded(submit, MAX_JSON_BYTES).toString(Charsets.UTF_8))
                            if (accepted.optString("requestId") != record.requestId ||
                                accepted.optString("androidDeviceId") != record.deviceId ||
                                accepted.optString("state") != "pending") return Result.failure()
                        }
                        code == 400 || code == 409 -> {
                            // A concurrent foreground submit may already have consumed this
                            // one-time challenge. The following bound GET decides whether it did.
                        }
                        code == 429 || code >= 500 -> throw IOException(
                            "Windows enrollment listener returned HTTP $code."
                        )
                        else -> return Result.failure()
                    }
                } finally {
                    submit.disconnect()
                }
                status = readStatus(record, tls) ?: return Result.retry()
            }
            if (status == null) return Result.retry()
            if (record.stage == InfinityConnectPendingEnrollment.Stage.SUBMITTING &&
                !store.updatePreservingEncryptedSubmission(
                    record.copy(stage = InfinityConnectPendingEnrollment.Stage.PENDING)
                )) return Result.failure()
            when (status.optString("state")) {
                "pending" -> return Result.retry()
                "rejected", "expired" -> {
                    if (!persistEnrollmentUiState(status.optString("state"))) return Result.retry()
                    if (!store.clear()) return Result.retry()
                    return Result.failure()
                }
                "approved" -> {
                    val certificate = open(
                        record.enrollmentBaseUrl,
                        "/v1/enrollment/requests/${record.requestId}/certificate?androidDeviceId=${record.deviceId}&csrSha256=${record.csrSha256}",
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
                            record.clientKeyAlias, chain, record.clientCaSha256
                        )
                    } finally {
                        chain.fill(0)
                    }
                    // Reflect background recovery in the enrollment panel before deleting
                    // the durable checkpoint. If persistence fails, retry remains safe:
                    // the same approved certificate is revalidated and reinstalled idempotently.
                    if (!persistEnrollmentUiState("approved")) return Result.retry()
                    if (!store.clear()) return Result.retry()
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

    /** Returns null only when Windows has no durable request for this exact ID/device pair. */
    private fun persistEnrollmentUiState(state: String): Boolean {
        require(state in setOf("approved", "rejected", "expired"))
        return applicationContext.getSharedPreferences(
            "infinity_connect_enrollment", Context.MODE_PRIVATE
        ).edit().putString("online_state", state).commit()
    }

    private fun readStatus(
        record: InfinityConnectPendingEnrollment,
        tls: javax.net.ssl.SSLContext
    ): JSONObject? {
        val connection = open(
            record.enrollmentBaseUrl,
            "/v1/enrollment/requests/${record.requestId}?androidDeviceId=${record.deviceId}",
            tls
        )
        return try {
            connection.requestMethod = "GET"
            connection.setRequestProperty("Accept", "application/json")
            val code = connection.responseCode
            if (code == 404) return null
            if (code == 429 || code >= 500) {
                throw IOException("Windows enrollment status returned HTTP $code.")
            }
            if (code != 200) throw IllegalStateException(
                "Windows enrollment status returned HTTP $code."
            )
            val status = JSONObject(readBounded(connection, MAX_JSON_BYTES).toString(Charsets.UTF_8))
            if (status.optString("requestId") != record.requestId ||
                status.optString("androidDeviceId") != record.deviceId ||
                !status.optString("csrSha256").equals(record.csrSha256, ignoreCase = true)) {
                throw SecurityException("Windows enrollment status does not match the encrypted request checkpoint.")
            }
            status
        } finally {
            connection.disconnect()
        }
    }

    private fun open(base: String, path: String, tls: javax.net.ssl.SSLContext): HttpsURLConnection {
        val root = URL(base.trimEnd('/') + "/")
        val url = URL(root, path)
        val allowedQuery = url.query == null || url.query.matches(
            Regex("androidDeviceId=[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}(?:&csrSha256=[A-Fa-f0-9]{64})?")
        )
        require(url.protocol == "https" && url.host == root.host && url.port == root.port &&
            url.userInfo == null && url.ref == null && allowedQuery &&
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
                val record = store.load(allowExpiredCheckpoint = true)
                val shouldEnqueue = when {
                    record == null -> {
                        // load() may have detected malformed metadata and attempted cleanup.
                        // Retry through WorkManager if the cleanup still cannot commit.
                        val cleanupCommitted = store.clear()
                        infinityShouldEnqueueEnrollmentRecovery(
                            checkpointPresent = false,
                            checkpointExpired = false,
                            terminalStatePersisted = false,
                            checkpointCleanupCommitted = cleanupCommitted,
                            hasEncryptedSubmission = false
                        )
                    }
                    infinityEnrollmentCheckpointExpired(
                        record.expiresAtEpochMillis, System.currentTimeMillis()
                    ) -> {
                        // Never erase the only durable record before the terminal UI state
                        // is committed. If either durable write fails, retry this transition.
                        val persisted = context.applicationContext.getSharedPreferences(
                            "infinity_connect_enrollment", Context.MODE_PRIVATE
                        ).edit().putString("online_state", "expired").commit()
                        val cleanupCommitted = persisted && store.clear()
                        infinityShouldEnqueueEnrollmentRecovery(
                            checkpointPresent = true,
                            checkpointExpired = true,
                            terminalStatePersisted = persisted,
                            checkpointCleanupCommitted = cleanupCommitted,
                            hasEncryptedSubmission = store.hasEncryptedSubmission()
                        )
                    }
                    else -> infinityShouldEnqueueEnrollmentRecovery(
                        checkpointPresent = true,
                        checkpointExpired = false,
                        terminalStatePersisted = false,
                        checkpointCleanupCommitted = false,
                        hasEncryptedSubmission = store.hasEncryptedSubmission()
                    )
                }
                if (!shouldEnqueue) return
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
