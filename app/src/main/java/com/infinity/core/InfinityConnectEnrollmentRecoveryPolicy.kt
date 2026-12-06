package com.infinity.core

/** A one-time signed challenge may be submitted only while valid and only if no server record exists. */
internal fun infinityMaySubmitEnrollmentChallenge(
    stage: InfinityConnectPendingEnrollment.Stage,
    serverRequestFound: Boolean,
    challengeExpiresAtEpochMillis: Long,
    nowMillis: Long
): Boolean =
    stage == InfinityConnectPendingEnrollment.Stage.SUBMITTING &&
        !serverRequestFound &&
        challengeExpiresAtEpochMillis > nowMillis

/** Expiry is terminal only for the durable enrollment checkpoint, not merely its one-time challenge. */
internal fun infinityEnrollmentCheckpointExpired(expiresAtEpochMillis: Long, nowMillis: Long): Boolean =
    expiresAtEpochMillis <= nowMillis


/** An unaccepted one-time request is terminal after its signed challenge expires. */
internal fun infinityEnrollmentSubmissionExpiredWithoutServerRecord(
    stage: InfinityConnectPendingEnrollment.Stage,
    serverRequestFound: Boolean,
    challengeExpiresAtEpochMillis: Long,
    nowMillis: Long
): Boolean =
    stage == InfinityConnectPendingEnrollment.Stage.SUBMITTING &&
        !serverRequestFound &&
        challengeExpiresAtEpochMillis <= nowMillis


/** A previously accepted request cannot remain pending when its durable Windows record is absent. */
internal fun infinityEnrollmentPendingRecordMissing(
    stage: InfinityConnectPendingEnrollment.Stage,
    serverRequestFound: Boolean
): Boolean =
    stage == InfinityConnectPendingEnrollment.Stage.PENDING && !serverRequestFound


/**
 * Decides whether the durable enrollment checkpoint still needs a WorkManager retry.
 * A missing/expired checkpoint is terminal only after its cleanup and UI-state commit
 * have both been durably acknowledged.
 */
internal fun infinityShouldEnqueueEnrollmentRecovery(
    checkpointPresent: Boolean,
    checkpointExpired: Boolean,
    terminalStatePersisted: Boolean,
    checkpointCleanupCommitted: Boolean,
    hasEncryptedSubmission: Boolean
): Boolean = when {
    !checkpointPresent -> !checkpointCleanupCommitted
    checkpointExpired -> !(terminalStatePersisted && checkpointCleanupCommitted)
    else -> hasEncryptedSubmission
}
