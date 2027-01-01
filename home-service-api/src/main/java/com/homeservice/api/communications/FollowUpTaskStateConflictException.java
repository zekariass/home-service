package com.homeservice.api.communications;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: the follow-up task is not OPEN (completed); retrying does not help. */
public class FollowUpTaskStateConflictException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:follow-up-task-state-conflict";

	public FollowUpTaskStateConflictException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "This follow-up task is not open.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Task not open");
		return problem;
	}

}
