package com.homeservice.api.support;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: the record's state (a meet-and-greet's or a first-visit review's) does not allow the step, or another open or approved meet-and-greet exists for the provider, household and category; retrying does not help. */
public class SafeguardingStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:safeguarding-state-conflict";

	public SafeguardingStateConflictException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	/** With the transition table's rejection as its cause. */
	public SafeguardingStateConflictException(Throwable cause) {
		super(HttpStatus.CONFLICT, problem(), cause);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The record is not in a state that allows this.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Not allowed in the current state");
		return problem;
	}

}
