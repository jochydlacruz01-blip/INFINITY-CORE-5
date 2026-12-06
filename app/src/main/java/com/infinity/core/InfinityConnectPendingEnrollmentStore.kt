package com.infinity.core

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Durable checkpoint for an Android CONNECT enrollment.
 * Submission material is stored only as AES-GCM ciphertext; device private keys and certificates
 * remain in Android Keystore and are never serialized into this preferences store.
 */
internal data class InfinityConnectPendingEnrollment(
    val requestId: String,
    val deviceId: String,
    val csrSha256: String,
    val companionDeviceId: String,
    val expiresAtEpochMillis: Long,
    val challengeExpiresAtEpochMillis: Long = expiresAtEpochMillis,
    val enrollmentBaseUrl: String,
    val serverCertificateSha256: String,
    val caSha256: String,
    val stage: Stage,
    val clientKeyAlias: String = "infinity-connect-client-v1",
    val clientCaSha256: String = caSha256,
    val hasSeparateClientCa: Boolean = false
) {
    enum class Stage { SUBMITTING, PENDING }

    fun validate(
        nowMillis: Long = System.currentTimeMillis(),
        allowExpiredCheckpoint: Boolean = false
    ): InfinityConnectPendingEnrollment {
        require(isCanonicalUuid(requestId)) { "Invalid enrollment request ID." }
        require(isCanonicalUuid(deviceId)) { "Invalid client device ID." }
        require(isCanonicalUuid(companionDeviceId)) { "Invalid Companion device ID." }
        require(csrSha256.matches(Regex("[A-Fa-f0-9]{64}"))) { "Invalid CSR fingerprint." }
        require(serverCertificateSha256.matches(Regex("[A-Fa-f0-9]{64}"))) { "Invalid server fingerprint." }
        require(caSha256.matches(Regex("[A-Fa-f0-9]{64}"))) { "Invalid pairing CA fingerprint." }
        require(clientCaSha256.matches(Regex("[A-Fa-f0-9]{64}"))) { "Invalid client CA fingerprint." }
        require(hasSeparateClientCa == !clientCaSha256.equals(caSha256, ignoreCase = true)) {
            "The separate client CA flag must match the client CA fingerprint."
        }
        require(InfinityConnectIdentityKeyStore.isValidAlias(clientKeyAlias)) { "Invalid client key alias." }
        val url = java.net.URL(enrollmentBaseUrl)
        val effectivePort = if (url.port == -1) url.defaultPort else url.port
        require(url.protocol == "https" && url.host.isNotBlank() && effectivePort in 1..65535 &&
            url.userInfo == null && url.query == null && url.ref == null) { "Invalid enrollment URL." }
        require(expiresAtEpochMillis > 0L) { "Enrollment checkpoint expiry is invalid." }
        if (!allowExpiredCheckpoint) {
            require(expiresAtEpochMillis > nowMillis) { "Enrollment checkpoint is expired." }
        }
        if (expiresAtEpochMillis > nowMillis) {
            require(expiresAtEpochMillis <= nowMillis + 24L * 60 * 60 * 1000 + 60_000) {
                "Enrollment checkpoint has an invalid lifetime."
            }
        }
        require(challengeExpiresAtEpochMillis > 0 &&
            challengeExpiresAtEpochMillis <= expiresAtEpochMillis) {
            "Signed enrollment challenge expiry is invalid."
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

    /** Metadata-only compatibility path. New submission flows must use save(record, payload). */
    @Synchronized
    fun save(record: InfinityConnectPendingEnrollment): Boolean {
        record.validate()
        return persist(record, null)
    }

    /** Atomically persists metadata and the exact original POST body encrypted with AES-GCM. */
    @Synchronized
    fun save(record: InfinityConnectPendingEnrollment, submissionPayload: ByteArray): Boolean {
        record.validate()
        require(submissionPayload.isNotEmpty() && submissionPayload.size <= MAX_SUBMISSION_BYTES) {
            "Enrollment submission payload is outside its allowed size."
        }
        val encrypted = encryptSubmission(record, submissionPayload)
        // The encoded ciphertext is an immutable String; temporary byte buffers are
        // zeroed inside encryptSubmission before this value is returned.
        return persist(record, encrypted)
    }

    /** Updates mutable checkpoint metadata without discarding the encrypted original POST body. */
    @Synchronized
    fun updatePreservingEncryptedSubmission(record: InfinityConnectPendingEnrollment): Boolean {
        record.validate()
        val current = load() ?: return false
        if (!sameCheckpointIdentity(current, record)) return false
        val encrypted = prefs.getString(KEY_ENCRYPTED_SUBMISSION, null) ?: return false
        return persist(record, encrypted)
    }

    /** Decrypts only when the caller's immutable request identity matches the persisted checkpoint. */
    @Synchronized
    fun loadSubmission(
        record: InfinityConnectPendingEnrollment,
        allowExpiredCheckpoint: Boolean = false
    ): ByteArray? {
        val current = load(allowExpiredCheckpoint = allowExpiredCheckpoint) ?: return null
        if (!sameCheckpointIdentity(current, record)) return null
        val encoded = prefs.getString(KEY_ENCRYPTED_SUBMISSION, null) ?: return null
        return try { decryptSubmission(current, encoded) }
        catch (_: Exception) {
            clear()
            null
        }
    }

    @Synchronized
    fun hasEncryptedSubmission(): Boolean =
        !prefs.getString(KEY_ENCRYPTED_SUBMISSION, null).isNullOrBlank()

    private fun persist(record: InfinityConnectPendingEnrollment, encryptedSubmission: String?): Boolean {
        val editor = prefs.edit()
            .putString(KEY_REQUEST_ID, record.requestId)
            .putString(KEY_DEVICE_ID, record.deviceId)
            .putString(KEY_CSR_SHA256, record.csrSha256.uppercase())
            .putString(KEY_COMPANION_ID, record.companionDeviceId)
            .putLong(KEY_EXPIRES_AT, record.expiresAtEpochMillis)
            .putLong(KEY_CHALLENGE_EXPIRES_AT, record.challengeExpiresAtEpochMillis)
            .putString(KEY_BASE_URL, record.enrollmentBaseUrl)
            .putString(KEY_SERVER_PIN, record.serverCertificateSha256.uppercase())
            .putString(KEY_CA_PIN, record.caSha256.uppercase())
            .putString(KEY_CLIENT_CA_PIN, record.clientCaSha256.uppercase())
            .putBoolean(KEY_HAS_SEPARATE_CLIENT_CA, record.hasSeparateClientCa)
            .putString(KEY_STAGE, record.stage.name)
            .putString(KEY_CLIENT_KEY_ALIAS, record.clientKeyAlias)
        if (encryptedSubmission == null) editor.remove(KEY_ENCRYPTED_SUBMISSION)
        else editor.putString(KEY_ENCRYPTED_SUBMISSION, encryptedSubmission)
        return editor.commit()
    }

    private fun sameCheckpointIdentity(
        left: InfinityConnectPendingEnrollment,
        right: InfinityConnectPendingEnrollment
    ): Boolean =
        left.requestId == right.requestId &&
            left.deviceId == right.deviceId &&
            left.csrSha256.equals(right.csrSha256, ignoreCase = true) &&
            left.companionDeviceId == right.companionDeviceId &&
            left.challengeExpiresAtEpochMillis == right.challengeExpiresAtEpochMillis &&
            left.enrollmentBaseUrl == right.enrollmentBaseUrl &&
            left.serverCertificateSha256.equals(right.serverCertificateSha256, ignoreCase = true) &&
            left.caSha256.equals(right.caSha256, ignoreCase = true) &&
            left.clientCaSha256.equals(right.clientCaSha256, ignoreCase = true) &&
            left.hasSeparateClientCa == right.hasSeparateClientCa &&
            left.clientKeyAlias == right.clientKeyAlias

    private fun encryptSubmission(record: InfinityConnectPendingEnrollment, plaintext: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateCheckpointKey())
        val aad = associatedData(record)
        try { cipher.updateAAD(aad) } finally { aad.fill(0) }
        val encrypted = cipher.doFinal(plaintext)
        val packed = ByteArray(cipher.iv.size + encrypted.size)
        return try {
            System.arraycopy(cipher.iv, 0, packed, 0, cipher.iv.size)
            System.arraycopy(encrypted, 0, packed, cipher.iv.size, encrypted.size)
            Base64.encodeToString(packed, Base64.NO_WRAP)
        } finally {
            encrypted.fill(0)
            packed.fill(0)
        }
    }

    private fun decryptSubmission(record: InfinityConnectPendingEnrollment, encoded: String): ByteArray {
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        require(packed.size > GCM_IV_BYTES + GCM_TAG_BYTES / 8) { "Encrypted enrollment checkpoint is truncated." }
        val iv = packed.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = packed.copyOfRange(GCM_IV_BYTES, packed.size)
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateCheckpointKey(), GCMParameterSpec(GCM_TAG_BYTES, iv))
            val aad = associatedData(record)
            try { cipher.updateAAD(aad) } finally { aad.fill(0) }
            cipher.doFinal(ciphertext)
        } finally {
            packed.fill(0)
            iv.fill(0)
            ciphertext.fill(0)
        }
    }

    private fun getOrCreateCheckpointKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(CHECKPOINT_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                CHECKPOINT_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }

    private fun associatedData(record: InfinityConnectPendingEnrollment): ByteArray =
        (if (record.hasSeparateClientCa) {
            listOf(
                AAD_VERSION_V3, record.requestId, record.deviceId, record.csrSha256.uppercase(),
                record.companionDeviceId, record.challengeExpiresAtEpochMillis.toString(),
                record.enrollmentBaseUrl, record.serverCertificateSha256.uppercase(),
                record.caSha256.uppercase(), record.clientCaSha256.uppercase(), record.clientKeyAlias
            )
        } else {
            // Preserve the exact V2 AAD for checkpoints created before dual-root enrollment.
            listOf(
                AAD_VERSION, record.requestId, record.deviceId, record.csrSha256.uppercase(),
                record.companionDeviceId, record.challengeExpiresAtEpochMillis.toString(),
                record.enrollmentBaseUrl, record.serverCertificateSha256.uppercase(),
                record.caSha256.uppercase(), record.clientKeyAlias
            )
        }).joinToString("|").toByteArray(Charsets.UTF_8)

    @Synchronized
    fun load(
        nowMillis: Long = System.currentTimeMillis(),
        allowExpiredCheckpoint: Boolean = false
    ): InfinityConnectPendingEnrollment? {
        if (!prefs.contains(KEY_REQUEST_ID)) return null
        return runCatching {
            val checkpointExpiry = prefs.getLong(KEY_EXPIRES_AT, 0L)
            InfinityConnectPendingEnrollment(
                requestId = requireNotNull(prefs.getString(KEY_REQUEST_ID, null)),
                deviceId = requireNotNull(prefs.getString(KEY_DEVICE_ID, null)),
                csrSha256 = requireNotNull(prefs.getString(KEY_CSR_SHA256, null)),
                companionDeviceId = requireNotNull(prefs.getString(KEY_COMPANION_ID, null)),
                expiresAtEpochMillis = checkpointExpiry,
                challengeExpiresAtEpochMillis = prefs.getLong(KEY_CHALLENGE_EXPIRES_AT, 0L),
                enrollmentBaseUrl = requireNotNull(prefs.getString(KEY_BASE_URL, null)),
                serverCertificateSha256 = requireNotNull(prefs.getString(KEY_SERVER_PIN, null)),
                caSha256 = requireNotNull(prefs.getString(KEY_CA_PIN, null)),
                clientCaSha256 = prefs.getString(KEY_CLIENT_CA_PIN, null)
                    ?: requireNotNull(prefs.getString(KEY_CA_PIN, null)),
                hasSeparateClientCa = prefs.getBoolean(KEY_HAS_SEPARATE_CLIENT_CA, false),
                stage = InfinityConnectPendingEnrollment.Stage.valueOf(
                    requireNotNull(prefs.getString(KEY_STAGE, null))
                ),
                clientKeyAlias = requireNotNull(prefs.getString(KEY_CLIENT_KEY_ALIAS, "infinity-connect-client-v1"))
            ).validate(nowMillis, allowExpiredCheckpoint)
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
        private const val KEY_CHALLENGE_EXPIRES_AT = "challenge_expires_at_epoch_ms"
        private const val KEY_BASE_URL = "enrollment_base_url"
        private const val KEY_SERVER_PIN = "server_certificate_sha256"
        private const val KEY_CA_PIN = "ca_sha256"
        private const val KEY_CLIENT_CA_PIN = "client_ca_sha256"
        private const val KEY_HAS_SEPARATE_CLIENT_CA = "has_separate_client_ca"
        private const val KEY_STAGE = "stage"
        private const val KEY_CLIENT_KEY_ALIAS = "client_key_alias"
        private const val KEY_ENCRYPTED_SUBMISSION = "encrypted_submission"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val CHECKPOINT_KEY_ALIAS = "infinity-connect-enrollment-checkpoint-aes-v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AAD_VERSION = "INFINITY-CONNECT-CHECKPOINT-V2"
        private const val AAD_VERSION_V3 = "INFINITY-CONNECT-CHECKPOINT-V3"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BYTES = 128
        private const val MAX_SUBMISSION_BYTES = 32 * 1024
    }
}
