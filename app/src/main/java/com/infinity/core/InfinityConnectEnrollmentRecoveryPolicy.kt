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
