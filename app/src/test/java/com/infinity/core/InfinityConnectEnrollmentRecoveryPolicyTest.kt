package com.infinity.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InfinityConnectEnrollmentRecoveryPolicyTest {
    @Test fun challengeIsSubmittedOnlyWhenStillValidAndNoServerRequestExists() {
        val now = 1_000_000L
        assertTrue(infinityMaySubmitEnrollmentChallenge(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, false, now + 1, now
        ))
        assertFalse(infinityMaySubmitEnrollmentChallenge(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, false, now, now
        ))
        assertFalse(infinityMaySubmitEnrollmentChallenge(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, false, now - 1, now
        ))
    }

    @Test fun anExistingServerRequestIsNeverSubmittedAgain() {
        assertFalse(infinityMaySubmitEnrollmentChallenge(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, true, 2_000_000L, 1_000_000L
        ))
        assertFalse(infinityMaySubmitEnrollmentChallenge(
            InfinityConnectPendingEnrollment.Stage.PENDING, false, 2_000_000L, 1_000_000L
        ))
    }

    @Test fun expiredChallengeCanStillRecoverAnAlreadyAcceptedRequest() {
        // A matching GET status is handled before the submit policy is evaluated.
        assertFalse(infinityMaySubmitEnrollmentChallenge(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, true, 900L, 1_000L
        ))
    }
    @Test fun checkpointExpiryIsTerminalAtTheExactDeadline() {
        val deadline = 50_000L
        assertFalse(infinityEnrollmentCheckpointExpired(deadline + 1, deadline))
        assertTrue(infinityEnrollmentCheckpointExpired(deadline, deadline))
        assertTrue(infinityEnrollmentCheckpointExpired(deadline - 1, deadline))
    }
    
    @Test fun missingServerRequestAfterChallengeExpiryBecomesTerminal() {
        val now = 1_000L
        assertTrue(infinityEnrollmentSubmissionExpiredWithoutServerRecord(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, false, now, now
        ))
        assertTrue(infinityEnrollmentSubmissionExpiredWithoutServerRecord(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, false, now - 1, now
        ))
        assertFalse(infinityEnrollmentSubmissionExpiredWithoutServerRecord(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, true, now - 1, now
        ))
        assertFalse(infinityEnrollmentSubmissionExpiredWithoutServerRecord(
            InfinityConnectPendingEnrollment.Stage.PENDING, false, now - 1, now
        ))
        assertFalse(infinityEnrollmentSubmissionExpiredWithoutServerRecord(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, false, now + 1, now
        ))
    }


    @Test fun pendingCheckpointWithMissingWindowsRecordBecomesTerminal() {
        assertTrue(infinityEnrollmentPendingRecordMissing(
            InfinityConnectPendingEnrollment.Stage.PENDING, serverRequestFound = false
        ))
        assertFalse(infinityEnrollmentPendingRecordMissing(
            InfinityConnectPendingEnrollment.Stage.PENDING, serverRequestFound = true
        ))
        assertFalse(infinityEnrollmentPendingRecordMissing(
            InfinityConnectPendingEnrollment.Stage.SUBMITTING, serverRequestFound = false
        ))
    }

    @Test fun missingCheckpointRetriesWhenCleanupCannotBeCommitted() {
        assertTrue(infinityShouldEnqueueEnrollmentRecovery(
            checkpointPresent = false,
            checkpointExpired = false,
            terminalStatePersisted = false,
            checkpointCleanupCommitted = false,
            hasEncryptedSubmission = false
        ))
        assertFalse(infinityShouldEnqueueEnrollmentRecovery(
            checkpointPresent = false,
            checkpointExpired = false,
            terminalStatePersisted = false,
            checkpointCleanupCommitted = true,
            hasEncryptedSubmission = false
        ))
    }

    @Test fun expiredCheckpointRetriesUntilUiStateAndCleanupAreBothCommitted() {
        assertTrue(infinityShouldEnqueueEnrollmentRecovery(
            checkpointPresent = true,
            checkpointExpired = true,
            terminalStatePersisted = false,
            checkpointCleanupCommitted = false,
            hasEncryptedSubmission = true
        ))
        assertTrue(infinityShouldEnqueueEnrollmentRecovery(
            checkpointPresent = true,
            checkpointExpired = true,
            terminalStatePersisted = true,
            checkpointCleanupCommitted = false,
            hasEncryptedSubmission = true
        ))
        assertFalse(infinityShouldEnqueueEnrollmentRecovery(
            checkpointPresent = true,
            checkpointExpired = true,
            terminalStatePersisted = true,
            checkpointCleanupCommitted = true,
            hasEncryptedSubmission = true
        ))
    }

    @Test fun activeCheckpointIsScheduledOnlyWhenEncryptedSubmissionExists() {
        assertTrue(infinityShouldEnqueueEnrollmentRecovery(
            checkpointPresent = true,
            checkpointExpired = false,
            terminalStatePersisted = false,
            checkpointCleanupCommitted = false,
            hasEncryptedSubmission = true
        ))
        assertFalse(infinityShouldEnqueueEnrollmentRecovery(
            checkpointPresent = true,
            checkpointExpired = false,
            terminalStatePersisted = false,
            checkpointCleanupCommitted = false,
            hasEncryptedSubmission = false
        ))
    }

}
