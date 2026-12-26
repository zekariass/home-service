package com.homeservice.api.assignment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: an enhanced-tier override's approval was REJECTED; the assignment can only be cancelled or lapse. */
public class OverrideApprovalRejectedException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:override-approval-rejected";

	public OverrideApprovalRejectedException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The override of this enhanced-tier assignment was rejected.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Approval rejected");
		return problem;
	}

}
