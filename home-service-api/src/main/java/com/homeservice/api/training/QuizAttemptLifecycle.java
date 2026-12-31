package com.homeservice.api.training;

import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.Guard;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionTable;

/**
 * The quiz attempt status domain (training.yaml, "Status domains"). Created ISSUED by the
 * provider ({@code issueMyQuizAttempt}, whose guards the service checks: the module PUBLISHED with
 * a quiz, the current version, no open attempt, no counted PASSED one, the retake rules). The
 * provider submits it before its expiry, by the server's clock; the system expires it at
 * {@code expiresAt} (timer {@code training.quiz-attempt-expiry:<attemptId>}). The outcome, PASSED
 * or FAILED, is a fact of the submission, not a status. The service validates the answers first
 * (422), so the table is reached only with a valid submission.
 * <p>
 * Voiding by staff (ISSUED or SUBMITTED to VOIDED) arrives with the staff records (P1.T1b-2).
 */
public final class QuizAttemptLifecycle {

	/** The record type of quiz attempts in the status history. */
	public static final String RECORD_TYPE = "training.quiz-attempt";

	/** The event of an attempt's first history entry. */
	public static final String ISSUED_EVENT = "ISSUE";

	public enum Event {

		SUBMIT, EXPIRE

	}

	/** @param beforeExpiry the server's clock is before the attempt's {@code expiresAt} */
	public record Context(boolean beforeExpiry) {

	}

	public static final Guard<Context> RECEIVED_BEFORE_EXPIRY = Guard.of("received-before-expiry",
			Context::beforeExpiry);

	public static final Guard<Context> EXPIRY_REACHED = Guard.of("expiry-reached", context -> !context.beforeExpiry());

	/** The attempt's expiry timer is no longer needed. */
	public static final SideEffect CANCEL_EXPIRY_TIMER = SideEffect.named("cancel-expiry-timer");

	/**
	 * A counted PASSED result may complete the module (training.yaml "COMPLETIONS"): evaluate the
	 * provider's completion of it.
	 */
	public static final SideEffect EVALUATE_COMPLETION = SideEffect.named("evaluate-completion");

	public static final TransitionTable<QuizAttemptStatus, Event, Context> TABLE = TransitionTable
		.builder("training-quiz-attempt", QuizAttemptStatus.class, Event.class, Context.class)
		.transition(QuizAttemptStatus.ISSUED, Event.SUBMIT, QuizAttemptStatus.SUBMITTED)
		.allowedActors(ActorType.PROVIDER)
		.guard(RECEIVED_BEFORE_EXPIRY)
		.sideEffects(CANCEL_EXPIRY_TIMER, EVALUATE_COMPLETION)
		.add()
		.transition(QuizAttemptStatus.ISSUED, Event.EXPIRE, QuizAttemptStatus.EXPIRED)
		.allowedActors(ActorType.SYSTEM)
		.guard(EXPIRY_REACHED)
		.add()
		.build();

	private QuizAttemptLifecycle() {
	}

}
