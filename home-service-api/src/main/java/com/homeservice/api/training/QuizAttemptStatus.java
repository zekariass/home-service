package com.homeservice.api.training;

/**
 * ISSUED: open, to be answered and submitted before its expiry. SUBMITTED: graded by the server.
 * EXPIRED: never submitted in time; not a failure, but staff see it (Q4). VOIDED: cancelled by
 * staff; it does not count (training.yaml QuizAttemptStatus).
 */
public enum QuizAttemptStatus {

	ISSUED, SUBMITTED, EXPIRED, VOIDED

}
