package com.homeservice.api.assignment;

import java.net.URI;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 409: an enhanced-tier override's approval is still PENDING (OVERRIDES AND MAKER-CHECKER). */
public class OverrideApprovalPendingException extends ErrorResponseException {

	public static final String TYPE = "urn:home-service:problem:override-approval-pending";

	public OverrideApprovalPendingException() {
		super(HttpStatus.CONFLICT, problem(), null);
	}

	private static ProblemDetail problem() {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "The override of this enhanced-tier assignment is waiting for its approval.");
		problem.setType(URI.create(TYPE));
		problem.setTitle("Approval pending");
		return problem;
	}

}
