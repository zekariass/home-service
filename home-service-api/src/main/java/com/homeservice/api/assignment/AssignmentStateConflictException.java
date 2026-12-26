package com.homeservice.api.assignment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: the assignment's, slot's or occurrence's state does not allow the step; retrying does not help. */
public class AssignmentStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:assignment-state-conflict";

	public AssignmentStateConflictException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The assignment, slot or occurrence is not in a state that allows this.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Not allowed in the current state");
		return problem;
	}

}
