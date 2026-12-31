package com.homeservice.api.training;

import java.net.URI;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

import com.homeservice.api.shared.statemachine.TransitionRejectedException;

/**
 * The record's state does not allow this (409
 * {@code urn:home-service:problem:training-state-conflict}): a retired module, a version that is
 * not current, a module without a quiz; retrying does not help. A transition the table rejected is
 * its {@link #getCause() cause}. The message names states and codes only, never content.
 */
public class TrainingStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:training-state-conflict";

	private final String diagnostic;

	public TrainingStateConflictException(String diagnostic) {
		this(diagnostic, null);
	}

	public TrainingStateConflictException(TransitionRejectedException rejection) {
		this(rejection.getMessage(), rejection);
	}

	private TrainingStateConflictException(@Nullable String diagnostic, @Nullable Throwable cause) {
		super(HttpStatus.CONFLICT, problem(), cause);
		this.diagnostic = (diagnostic == null) ? "" : diagnostic;
	}

	@Override
	public String getMessage() {
		return "Training state conflict: " + this.diagnostic;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"The record's current state does not allow this action.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Not allowed in the current state");
		return problem;
	}

}
