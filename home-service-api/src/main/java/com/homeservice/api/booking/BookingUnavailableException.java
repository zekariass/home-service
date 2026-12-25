package com.homeservice.api.booking;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The market is not ready for the action, for example accepting an offer in a market whose
 * invoice number series is not configured: answered with 503, problem type {@value #TYPE}. Nothing
 * was changed; the action can be tried again once the market is configured.
 */
public class BookingUnavailableException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:booking-unavailable";

	public BookingUnavailableException(String detail) {
		super(HttpStatus.SERVICE_UNAVAILABLE, problem(detail), null);
	}

	private static ProblemDetail problem(String detail) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, detail);
		problem.setType(URI.create(TYPE));
		problem.setTitle("Not available in this market yet");
		return problem;
	}

}
