package com.homeservice.api.promotions;

import java.net.URI;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

import com.homeservice.api.shared.statemachine.TransitionRejectedException;

/**
 * The record's state does not allow this (409 {@code urn:home-service:problem:promotion-state-conflict}):
 * an APPLIED discount, a promotion that is not a DRAFT, a second referral programme; retrying does
 * not help. A transition the table rejected is its {@link #getCause() cause}. The message names
 * states and IDs only.
 */
public class PromotionStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:promotion-state-conflict";

	private final String diagnostic;

	public PromotionStateConflictException(String diagnostic) {
		this(diagnostic, null);
	}

	public PromotionStateConflictException(TransitionRejectedException rejection) {
		this(rejection.getMessage(), rejection);
	}

	private PromotionStateConflictException(@Nullable String diagnostic, @Nullable Throwable cause) {
		super(HttpStatus.CONFLICT, problem(), cause);
		this.diagnostic = (diagnostic == null) ? "" : diagnostic;
	}

	@Override
	public String getMessage() {
		return "Promotion state conflict: " + this.diagnostic;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"The record's current state does not allow this action.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("State conflict");
		return problem;
	}

}
