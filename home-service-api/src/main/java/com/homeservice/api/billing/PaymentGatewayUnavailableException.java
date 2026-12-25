package com.homeservice.api.billing;

import java.net.URI;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * A payment request whose outcome cannot be decided now (503
 * {@code urn:home-service:problem:payment-gateway-unavailable}, with {@code Retry-After}).
 * <p>
 * Usually the gateway did not answer, or answered with an error that leaves the outcome unknown: the
 * attempt stays {@link PaymentAttemptStatus#CREATED}, and retrying with the same idempotency key asks
 * the gateway again with the same gateway idempotency key, so it never starts a second charge. Also
 * the answer when the fresh verify of an earlier attempt gets no answer. When the API's own
 * dependency is down (the rate-limit counters cannot be reached), {@link #checkoutUnavailable} says
 * so instead of blaming the payment provider.
 * <p>
 * Every one is logged as a WARN when it is raised, with its diagnostic (IDs only, never personal
 * data or a token) and the class of its cause; the cause itself, whose message can carry hosts or
 * gateway text, only at DEBUG. The shared exception handler does not log answered problems.
 */
public class PaymentGatewayUnavailableException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:payment-gateway-unavailable";

	/**
	 * The {@code Retry-After} of the answer, in seconds. An API limit, ILLUSTRATIVE until load-tested
	 * (contract billing.yaml, "CONFIGURATION").
	 */
	static final int RETRY_AFTER_SECONDS = 5;

	static final String GATEWAY_DETAIL = "The payment provider did not answer. Retry with the same Idempotency-Key.";

	static final String CHECKOUT_DETAIL = "Payments are briefly unavailable. Retry with the same Idempotency-Key.";

	private static final Logger log = LoggerFactory.getLogger(PaymentGatewayUnavailableException.class);

	private final String diagnostic;

	/** The gateway did not answer, so the outcome is unknown. */
	public PaymentGatewayUnavailableException(String diagnostic, Throwable cause) {
		this(diagnostic, cause, "Payment provider unavailable", GATEWAY_DETAIL);
	}

	private PaymentGatewayUnavailableException(String diagnostic, Throwable cause, String title, String detail) {
		super(HttpStatus.SERVICE_UNAVAILABLE, problem(title, detail), cause);
		this.diagnostic = diagnostic;
		getHeaders().set(HttpHeaders.RETRY_AFTER, Integer.toString(RETRY_AFTER_SECONDS));
		log.warn("Answering 503: {} (cause {})", diagnostic, cause.getClass().getName());
		log.debug("Cause of the 503: {}", diagnostic, cause);
	}

	/** One of the API's own dependencies is down (not the payment provider), so nothing was started. */
	public static PaymentGatewayUnavailableException checkoutUnavailable(String diagnostic, Throwable cause) {
		return new PaymentGatewayUnavailableException(diagnostic, cause, "Payments briefly unavailable",
				CHECKOUT_DETAIL);
	}

	@Override
	public String getMessage() {
		return this.diagnostic;
	}

	private static ProblemDetail problem(String title, String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, detail);
		problem.setType(URI.create(TYPE));
		problem.setTitle(title);
		return problem;
	}

}
