package com.homeservice.api.training;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A quiz operation the provider app shows its own message for (409, training.yaml QuizConflict):
 * another attempt is open, the retake rules refuse a new one, the attempt is closed, or it was
 * submitted with other answers. The message names the kind only.
 */
public class QuizConflictException extends ErrorResponseException {

	public enum Kind {

		/** Another attempt of the module is ISSUED; {@code openAttemptId} names it. */
		ATTEMPT_OPEN("urn:home-service:problem:quiz-attempt-open", "Quiz attempt open",
				"Submit the open attempt of this quiz, or wait until it expires."),

		/** The retake rules refuse a new attempt (Q3); {@code availableAt} when waiting helps. */
		RETAKE_NOT_ALLOWED("urn:home-service:problem:quiz-retake-not-allowed", "Retake not allowed yet",
				"The retake rules do not allow a new attempt of this quiz now."),

		/** The attempt EXPIRED (or its answers arrived after its expiry) or was VOIDED. */
		ATTEMPT_CLOSED("urn:home-service:problem:quiz-attempt-closed", "Quiz attempt closed",
				"This attempt can no longer be submitted."),

		/** The attempt was submitted with other answers; its result stands. */
		ALREADY_SUBMITTED("urn:home-service:problem:quiz-attempt-already-submitted", "Quiz attempt already submitted",
				"This attempt was submitted with other answers; its result stands.");

		private final String type;

		private final String title;

		private final String detail;

		Kind(String type, String title, String detail) {
			this.type = type;
			this.title = title;
			this.detail = detail;
		}

		public String type() {
			return this.type;
		}

	}

	private final Kind kind;

	private QuizConflictException(Kind kind, ProblemDetail problem) {
		super(HttpStatus.CONFLICT, problem, null);
		this.kind = kind;
	}

	public static QuizConflictException attemptOpen(UUID openAttemptId) {
		ProblemDetail problem = problem(Kind.ATTEMPT_OPEN);
		problem.setProperty("openAttemptId", openAttemptId.toString());
		return new QuizConflictException(Kind.ATTEMPT_OPEN, problem);
	}

	public static QuizConflictException retakeNotAllowed(@Nullable Instant availableAt) {
		ProblemDetail problem = problem(Kind.RETAKE_NOT_ALLOWED);
		if (availableAt != null) {
			problem.setProperty("availableAt", availableAt.toString());
		}
		return new QuizConflictException(Kind.RETAKE_NOT_ALLOWED, problem);
	}

	public static QuizConflictException closed() {
		return new QuizConflictException(Kind.ATTEMPT_CLOSED, problem(Kind.ATTEMPT_CLOSED));
	}

	public static QuizConflictException alreadySubmitted() {
		return new QuizConflictException(Kind.ALREADY_SUBMITTED, problem(Kind.ALREADY_SUBMITTED));
	}

	public Kind kind() {
		return this.kind;
	}

	@Override
	public String getMessage() {
		return "Quiz conflict: " + this.kind;
	}

	private static ProblemDetail problem(Kind kind) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, kind.detail);
		problem.setType(URI.create(kind.type));
		problem.setTitle(kind.title);
		return problem;
	}

}
