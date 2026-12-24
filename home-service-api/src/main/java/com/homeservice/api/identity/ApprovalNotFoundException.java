package com.homeservice.api.identity;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No approval request with this ID in the current market. Answered with 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No approval request with this ID in this market.")
public class ApprovalNotFoundException extends RuntimeException {

	public ApprovalNotFoundException(UUID id) {
		super("No approval request " + id + " in the current market");
	}

}
