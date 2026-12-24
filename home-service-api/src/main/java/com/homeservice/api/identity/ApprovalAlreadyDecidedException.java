package com.homeservice.api.identity;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The approval request is no longer pending. Answered with 409. */
@ResponseStatus(code = HttpStatus.CONFLICT, reason = "The approval request is already decided.")
public class ApprovalAlreadyDecidedException extends RuntimeException {

	public ApprovalAlreadyDecidedException() {
		super("The approval request is already decided");
	}

}
