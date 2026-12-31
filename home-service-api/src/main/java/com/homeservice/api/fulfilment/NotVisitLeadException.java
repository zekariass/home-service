package com.homeservice.api.fulfilment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 403: the provider is a helper on this visit, and only the lead acts on it (Design §8.1). */
public class NotVisitLeadException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:not-visit-lead";

	public NotVisitLeadException() {
		super(HttpStatus.FORBIDDEN, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "Only the lead provider of this visit can record its progress.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Only the lead provider can do this");
		return problem;
	}

}
