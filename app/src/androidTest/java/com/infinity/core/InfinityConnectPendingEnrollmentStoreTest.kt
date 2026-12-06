package com.infinity.core

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class InfinityConnectPendingEnrollmentStoreTest {
    private fun record(now: Long = System.currentTimeMillis()) =
        InfinityConnectPendingEnrollment(
            requestId = UUID.randomUUID().toString(),
            deviceId = UUID.randomUUID().toString(),
            csrSha256 = "A".repeat(64),
            companionDeviceId = UUID.randomUUID().toString(),
            expiresAtEpochMillis = now + 24 * 60 * 60 * 1000L,
            challengeExpiresAtEpochMillis = now + 60 * 60 * 1000L,
            enrollmentBaseUrl = "https://192.168.1.20:7444/",
            serverCertificateSha256 = "B".repeat(64),
            caSha256 = "C".repeat(64),
            stage = InfinityConnectPendingEnrollment.Stage.SUBMITTING
        )

    @Test fun checkpointSurvivesStoreRecreationAndCanBeCleared() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val first = InfinityConnectPendingEnrollmentStore(context)
        first.clear()
        val expected = record()
        assertTrue(first.save(expected))

        val recreated = InfinityConnectPendingEnrollmentStore(context)
        assertEquals(expected, recreated.load())

        assertTrue(recreated.clear())
        assertNull(InfinityConnectPendingEnrollmentStore(context).load())
    }

    @Test fun encryptedSubmissionSurvivesStoreRecreationAndRejectsTampering() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = InfinityConnectPendingEnrollmentStore(context)
        store.clear()
        val expected = record()
        val payload = """{"requestId":"${expected.requestId}","csr":"public-material"}""".toByteArray()
        assertTrue(store.save(expected, payload))
        assertTrue(store.hasEncryptedSubmission())

        val prefs = context.getSharedPreferences("infinity_connect_pending_enrollment", Context.MODE_PRIVATE)
        val ciphertext = requireNotNull(prefs.getString("encrypted_submission", null))
        assertFalse(ciphertext.contains("public-material"))

        val recreated = InfinityConnectPendingEnrollmentStore(context)
        val restored = requireNotNull(recreated.load())
        assertEquals(expected, restored)
        assertArrayEquals(payload, recreated.loadSubmission(restored))

        val tampered = ciphertext.toCharArray()
        tampered[0] = if (tampered[0] == 'A') 'B' else 'A'
        assertTrue(prefs.edit().putString("encrypted_submission", String(tampered)).commit())
        assertNull(recreated.loadSubmission(restored))
        assertNull(recreated.load())
        assertFalse(recreated.hasEncryptedSubmission())
    }

    @Test fun updatingPendingStagePreservesExactEncryptedSubmission() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = InfinityConnectPendingEnrollmentStore(context)
        store.clear()
        val submitting = record()
        val payload = "{\\\"exact\\\":\\\"original-post-body\\\"}".toByteArray()
        assertTrue(store.save(submitting, payload))

        val pending = submitting.copy(
            stage = InfinityConnectPendingEnrollment.Stage.PENDING,
            expiresAtEpochMillis = submitting.expiresAtEpochMillis + 60 * 60 * 1000L
        )
        assertTrue(store.updatePreservingEncryptedSubmission(pending))
        val recreated = InfinityConnectPendingEnrollmentStore(context)
        assertEquals(pending, recreated.load())
        assertArrayEquals(payload, recreated.loadSubmission(requireNotNull(recreated.load())))
    }

    @Test fun separateClientAuthorityPinIsPersistedAndBoundToEncryptedSubmission() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = InfinityConnectPendingEnrollmentStore(context)
        store.clear()
        val expected = record().copy(
            clientCaSha256 = "D".repeat(64),
            hasSeparateClientCa = true
        )
        val payload = """{"requestId":"${expected.requestId}","csr":"same-original-body"}""".toByteArray()
        assertTrue(store.save(expected, payload))

        val recreated = InfinityConnectPendingEnrollmentStore(context)
        val restored = requireNotNull(recreated.load())
        assertEquals(expected, restored)
        assertArrayEquals(payload, recreated.loadSubmission(restored))
        assertNull(recreated.loadSubmission(restored.copy(clientCaSha256 = "E".repeat(64))))
    }

    @Test fun expiredOrMalformedCheckpointIsDiscarded() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = InfinityConnectPendingEnrollmentStore(context)
        store.clear()
        val expired = record(System.currentTimeMillis() - 2 * 60 * 60 * 1000)
            .copy(expiresAtEpochMillis = System.currentTimeMillis() - 1)
        assertTrue(runCatching { store.save(expired) }.isFailure)
        assertNull(store.load())
    }

    @Test fun recoveryCanReadExpiredCheckpointBeforeTerminalCleanup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = InfinityConnectPendingEnrollmentStore(context)
        store.clear()
        val expected = record()
        val payload = """{"requestId":"${expected.requestId}","original":"signed-challenge"}""".toByteArray()
        assertTrue(store.save(expected, payload))

        val expiredAt = System.currentTimeMillis() - 1L
        val prefs = context.getSharedPreferences("infinity_connect_pending_enrollment", Context.MODE_PRIVATE)
        assertTrue(prefs.edit()
            .putLong("expires_at_epoch_ms", expiredAt)
            .putLong("challenge_expires_at_epoch_ms", expiredAt)
            .commit())

        val recoveryRead = requireNotNull(store.load(allowExpiredCheckpoint = true))
        assertEquals(expiredAt, recoveryRead.expiresAtEpochMillis)
        assertArrayEquals(payload, store.loadSubmission(recoveryRead, allowExpiredCheckpoint = true))
        assertTrue(store.hasEncryptedSubmission())

        // Ordinary callers remain strict and clear an expired checkpoint.
        assertNull(store.load())
        assertFalse(store.hasEncryptedSubmission())
    }

    @Test fun checkpointContainsOnlyMetadataAndValidatesPinsAndUrl() {
        val now = System.currentTimeMillis()
        val valid = record(now)
        assertTrue(runCatching { valid.validate(now) }.isSuccess)
        assertTrue("HTTPS default port 443 must be accepted", runCatching {
            valid.copy(enrollmentBaseUrl = "https://192.168.1.20/").validate(now)
        }.isSuccess)
        assertTrue(runCatching { valid.copy(csrSha256 = "not-a-pin").validate(now) }.isFailure)
        assertTrue(runCatching { valid.copy(enrollmentBaseUrl = "http://192.168.1.20:7444/").validate(now) }.isFailure)
        assertTrue(runCatching { valid.copy(expiresAtEpochMillis = now + 25 * 60 * 60 * 1000L).validate(now) }.isFailure)
    }
}
