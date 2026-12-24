package com.homeservice.api.provider;

import java.net.URI;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

import com.homeservice.api.shared.statemachine.TransitionRejectedException;

/**
 * The record's current state does not allow the action (409
 * {@code urn:home-service:problem:provider-state-conflict}); retrying does not help. A transition
 * the table rejected is its {@link #getCause() cause}. The message names states and codes only.
 */
public class ProviderStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:provider-state-conflict";

	private final String diagnostic;

	public ProviderStateConflictException(String diagnostic) {
		this(diagnostic, null);
	}

	public ProviderStateConflictException(TransitionRejectedException rejection) {
		this(rejection.getMessage(), rejection);
	}

	private ProviderStateConflictException(@Nullable String diagnostic, @Nullable Throwable cause) {
		super(HttpStatus.CONFLICT, problem(), cause);
		this.diagnostic = (diagnostic == null) ? "" : diagnostic;
	}

	@Override
	public String getMessage() {
		return "Provider state conflict: " + this.diagnostic;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"The record's current state does not allow this action.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Provider state conflict");
		return problem;
	}

}
