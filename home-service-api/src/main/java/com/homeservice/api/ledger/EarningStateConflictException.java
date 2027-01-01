package com.homeservice.api.ledger;

import java.net.URI;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

import com.homeservice.api.shared.statemachine.TransitionRejectedException;

/**
 * The earning's state, a hold or a reversal request does not allow this (409
 * {@code urn:home-service:problem:earning-state-conflict}; ledger.yaml, PROBLEMS): retrying does not
 * help. The message names states and IDs only.
 */
public class EarningStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:earning-state-conflict";

	private static final long serialVersionUID = 1L;

	private final String diagnostic;

	public EarningStateConflictException(String diagnostic) {
		this(diagnostic, null);
	}

	public EarningStateConflictException(TransitionRejectedException rejection) {
		this(rejection.getMessage(), rejection);
	}

	private EarningStateConflictException(@Nullable String diagnostic, @Nullable Throwable cause) {
		super(HttpStatus.CONFLICT, problem(), cause);
		this.diagnostic = (diagnostic == null) ? "" : diagnostic;
	}

	@Override
	public String getMessage() {
		return "Earning state conflict: " + this.diagnostic;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"The earning's state, a hold or a reversal request does not allow this action.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("State conflict");
		return problem;
	}

}
