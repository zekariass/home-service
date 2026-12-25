package com.homeservice.api.billing;

import java.net.URI;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * An earlier attempt of the invoice still awaits the customer (409
 * {@code urn:home-service:problem:earlier-payment-awaiting}, contract
 * {@code EarlierPaymentAwaitingProblem}): the warning comes before a second charge. The problem
 * names each such attempt's method and channel only, newest first; no ID, amount, phone number or
 * checkout URL. The client resends with {@code acknowledgeEarlierAttemptAwaiting: true} if the
 * customer goes on.
 */
public class EarlierPaymentAwaitingException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:earlier-payment-awaiting";

	/** The most attempts the problem names (the contract's {@code maxItems}). */
	static final int MAX_LISTED = 20;

	private final List<EarlierAttempt> earlierAttempts;

	public EarlierPaymentAwaitingException(List<EarlierAttempt> earlierAttempts) {
		super(HttpStatus.CONFLICT, problem(earlierAttempts), null);
		if (earlierAttempts.isEmpty()) {
			throw new IllegalArgumentException("At least one earlier attempt");
		}
		this.earlierAttempts = List.copyOf(earlierAttempts.subList(0, Math.min(MAX_LISTED, earlierAttempts.size())));
	}

	public List<EarlierAttempt> earlierAttempts() {
		return this.earlierAttempts;
	}

	@Override
	public String getMessage() {
		return "Earlier payment awaiting the customer: " + this.earlierAttempts.size() + " attempt(s)";
	}

	private static ProblemDetail problem(List<EarlierAttempt> earlierAttempts) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"An earlier payment request is still waiting for approval. Approving both pays twice.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Earlier payment awaiting approval");
		problem.setProperty("earlierAttempts",
				earlierAttempts.stream()
					.limit(MAX_LISTED)
					.map(attempt -> Map.of("method", attempt.method(), "channel", attempt.channel().name()))
					.toList());
		return problem;
	}

	/** An earlier attempt as the warning names it. */
	public record EarlierAttempt(String method, PaymentAttemptChannel channel) {

	}

}
