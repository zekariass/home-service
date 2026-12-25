package com.homeservice.api.billing;

import java.net.URI;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The gateway did not answer, or answered with an error that leaves the outcome unknown (503
 * {@code urn:home-service:problem:payment-gateway-unavailable}, with {@code Retry-After}). The
 * attempt stays {@link PaymentAttemptStatus#CREATED}: retrying with the same idempotency key asks
 * the gateway again with the same gateway idempotency key, so it never starts a second charge. Also
 * the answer when the fresh verify of an earlier attempt gets no answer, or when the rate-limit
 * counters cannot be reached.
 */
public class PaymentGatewayUnavailableException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:payment-gateway-unavailable";

	/**
	 * The {@code Retry-After} of the answer, in seconds. An API limit, ILLUSTRATIVE until load-tested
	 * (contract billing.yaml, "CONFIGURATION").
	 */
	static final int RETRY_AFTER_SECONDS = 5;

	private final String diagnostic;

	public PaymentGatewayUnavailableException(String message, Throwable cause) {
		super(HttpStatus.SERVICE_UNAVAILABLE, problem(), cause);
		this.diagnostic = message;
		getHeaders().set(HttpHeaders.RETRY_AFTER, Integer.toString(RETRY_AFTER_SECONDS));
	}

	@Override
	public String getMessage() {
		return this.diagnostic;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
				"The payment provider did not answer. Retry with the same Idempotency-Key.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Payment provider unavailable");
		return problem;
	}

}
