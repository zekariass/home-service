package com.homeservice.api.promotions;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The invoice cannot take or lose a discount now (409
 * {@code urn:home-service:problem:promotion-checkout-locked}): a payment attempt is under way, or it
 * is paid, partly paid, closed or in a combined payment. Reload the checkout.
 */
public class PromotionCheckoutLockedException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:promotion-checkout-locked";

	private final String diagnostic;

	public PromotionCheckoutLockedException(String diagnostic) {
		super(HttpStatus.CONFLICT, problem(), null);
		this.diagnostic = diagnostic;
	}

	@Override
	public String getMessage() {
		return "Checkout locked: " + this.diagnostic;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
				"The invoice cannot take or lose a discount now. Reload the checkout.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Checkout locked");
		return problem;
	}

}
