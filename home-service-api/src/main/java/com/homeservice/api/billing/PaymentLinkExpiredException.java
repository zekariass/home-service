package com.homeservice.api.billing;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The payment link expired or was revoked (410 {@code urn:home-service:problem:payment-link-expired},
 * one problem for both). Nothing about the invoice is said.
 */
public class PaymentLinkExpiredException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:payment-link-expired";

	private final String diagnostic;

	public PaymentLinkExpiredException(String diagnostic) {
		super(HttpStatus.GONE, problem(), null);
		this.diagnostic = diagnostic;
	}

	@Override
	public String getMessage() {
		return "Payment link ended: " + this.diagnostic;
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.GONE,
				"This payment link can no longer be used. Ask for a new one.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Payment link expired");
		return problem;
	}

}
