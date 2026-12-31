package com.homeservice.api.assignment;

import java.net.URI;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 409 for the provider: the job offer can no longer be answered, whatever the reason (it expired,
 * was withdrawn, the visit changed, or the provider cannot take it now); the answer never says which
 * (assignment.yaml acceptMyJobOffer).
 * <p>
 * {@link #kept()} says whether an Idempotency-Key keeps this refusal (OFFLINE AND RETRIES): a refusal
 * caused by this offer's own state is kept, while one caused by a lock clash, a concurrent change or
 * the provider's time being taken elsewhere is not, so a retry is decided afresh.
 */
public class JobOfferUnavailableException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:job-offer-unavailable";

	private final boolean kept;

	JobOfferUnavailableException(boolean kept, @Nullable Throwable cause) {
		super(HttpStatus.CONFLICT, problem(), cause);
		this.kept = kept;
	}

	/** Whether an Idempotency-Key keeps this refusal and answers a retry with it again. */
	public boolean kept() {
		return this.kept;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"This job offer is no longer available.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Job no longer available");
		return problem;
	}

}
