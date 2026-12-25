package com.homeservice.api.assignment;

import java.net.URI;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The provider's time is already held or committed for an overlapping time, travel buffers included
 * (assignment.yaml CONCURRENCY; booking's 409 {@value #TYPE}, reused). Raised before the insert when
 * the overlap is seen under the provider lock, and for the exclusion constraint's violation
 * (SQLSTATE 23P01), the backstop. In the second case the caller's transaction is already failed and
 * rolls back. The message names the provider's ID only, never the other block's owner.
 */
public class ProviderHoldConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:provider-hold-conflict";

	private final UUID providerId;

	public ProviderHoldConflictException(UUID providerId, @Nullable Throwable cause) {
		super(HttpStatus.CONFLICT, problem(), cause);
		this.providerId = providerId;
	}

	public UUID providerId() {
		return this.providerId;
	}

	@Override
	public String getMessage() {
		return "The time of provider " + this.providerId + " is already held or committed";
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"The provider is already held for other work at this time.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Provider not available");
		return problem;
	}

}
