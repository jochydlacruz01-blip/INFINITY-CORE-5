package com.infinity.core

import android.content.Context
import android.content.SharedPreferences

/**
 * Durable, non-secret checkpoint for an Android CONNECT enrollment.
 * Never stores CSR bytes, challenge nonce, proof signature, private keys or certificates.
 */
internal data class InfinityConnectPendingEnrollment(
    val requestId: String,
    val deviceId: String,
    val csrSha256: String,
    val companionDeviceId: String,
    val expiresAtEpochMillis: Long,
    val enrollmentBaseUrl: String,
    val serverCertificateSha256: String,
    val caSha256: String,
    val stage: Stage
) {
    enum class Stage { SUBMITTING, PENDING }

    fun validate(nowMillis: Long = System.currentTimeMillis()): InfinityConnectPendingEnrollment {
        require(isCanonicalUuid(requestId)) { "Invalid enrollment request ID." }
        require(isCanonicalUuid(deviceId)) { "Invalid client device ID." }
        require(isCanonicalUuid(companionDeviceId)) { "Invalid Companion device ID." }
        require(csrSha256.matches(Regex("[A-Fa-f0-9]{64}"))) { "Invalid CSR fingerprint." }
        require(serverCertificateSha256.matches(Regex("[A-Fa-f0-9]{64}"))) { "Invalid server fingerprint." }
        require(caSha256.matches(Regex("[A-Fa-f0-9]{64}"))) { "Invalid CA fingerprint." }
        val url = java.net.URL(enrollmentBaseUrl)
        require(url.protocol == "https" && url.host.isNotBlank() && url.port in 1..65535 &&
            url.userInfo == null && url.query == null && url.ref == null) { "Invalid enrollment URL." }
        require(expiresAtEpochMillis > nowMillis &&
            expiresAtEpochMillis <= nowMillis + 24L * 60 * 60 * 1000 + 60_000) {
            "Enrollment checkpoint is expired or has an invalid lifetime."
        }
        return this
    }

    companion object {
        private fun isCanonicalUuid(value: String): Boolean =
            runCatching { java.util.UUID.fromString(value).toString() == value }.getOrDefault(false)
    }
}

/** SharedPreferences-backed checkpoint. commit() is intentional: it must finish before POST. */
internal class InfinityConnectPendingEnrollmentStore(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @Synchronized
    fun save(record: InfinityConnectPendingEnrollment): Boolean {
        record.validate()
        return prefs.edit()
            .putString(KEY_REQUEST_ID, record.requestId)
            .putString(KEY_DEVICE_ID, record.deviceId)
            .putString(KEY_CSR_SHA256, record.csrSha256.uppercase())
            .putString(KEY_COMPANION_ID, record.companionDeviceId)
            .putLong(KEY_EXPIRES_AT, record.expiresAtEpochMillis)
            .putString(KEY_BASE_URL, record.enrollmentBaseUrl)
            .putString(KEY_SERVER_PIN, record.serverCertificateSha256.uppercase())
            .putString(KEY_CA_PIN, record.caSha256.uppercase())
            .putString(KEY_STAGE, record.stage.name)
            .commit()
    }

    @Synchronized
    fun load(nowMillis: Long = System.currentTimeMillis()): InfinityConnectPendingEnrollment? {
        if (!prefs.contains(KEY_REQUEST_ID)) return null
        return runCatching {
            InfinityConnectPendingEnrollment(
                requestId = requireNotNull(prefs.getString(KEY_REQUEST_ID, null)),
                deviceId = requireNotNull(prefs.getString(KEY_DEVICE_ID, null)),
                csrSha256 = requireNotNull(prefs.getString(KEY_CSR_SHA256, null)),
                companionDeviceId = requireNotNull(prefs.getString(KEY_COMPANION_ID, null)),
                expiresAtEpochMillis = prefs.getLong(KEY_EXPIRES_AT, 0L),
                enrollmentBaseUrl = requireNotNull(prefs.getString(KEY_BASE_URL, null)),
                serverCertificateSha256 = requireNotNull(prefs.getString(KEY_SERVER_PIN, null)),
                caSha256 = requireNotNull(prefs.getString(KEY_CA_PIN, null)),
                stage = InfinityConnectPendingEnrollment.Stage.valueOf(
                    requireNotNull(prefs.getString(KEY_STAGE, null))
                )
            ).validate(nowMillis)
        }.getOrElse {
            clear()
            null
        }
    }

    @Synchronized
    fun clear(): Boolean = prefs.edit().clear().commit()

    companion object {
        private const val PREFERENCES_NAME = "infinity_connect_pending_enrollment"
        private const val KEY_REQUEST_ID = "request_id"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_CSR_SHA256 = "csr_sha256"
        private const val KEY_COMPANION_ID = "companion_device_id"
        private const val KEY_EXPIRES_AT = "expires_at_epoch_ms"
        private const val KEY_BASE_URL = "enrollment_base_url"
        private const val KEY_SERVER_PIN = "server_certificate_sha256"
        private const val KEY_CA_PIN = "ca_sha256"
        private const val KEY_STAGE = "stage"
    }
}
