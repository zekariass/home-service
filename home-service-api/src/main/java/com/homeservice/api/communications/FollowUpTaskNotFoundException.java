package com.homeservice.api.communications;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** 404: no such follow-up task in the market, or it is on a record the caller may not see. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No such follow-up task.")
public class FollowUpTaskNotFoundException extends RuntimeException {

	public FollowUpTaskNotFoundException() {
		super("No such follow-up task for the caller in the current market");
	}

}
