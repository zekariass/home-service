package com.homeservice.api.booking;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Staff changed a submitted request without saying why (contract {@code updateAdminRequest}: once
 * the request is submitted, {@code reason} is required). Answered with 400.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "A reason is required to change a submitted request.")
public class StaffReasonRequiredException extends RuntimeException {

	public StaffReasonRequiredException() {
		super("A reason is required to change a submitted request");
	}

}
