package com.homeservice.api.provider;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No leave request with this ID for this provider record in the current market. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No leave request with this ID.")
public class LeaveRequestNotFoundException extends RuntimeException {

	public LeaveRequestNotFoundException(UUID leaveRequestId) {
		super("No leave request " + leaveRequestId);
	}

}
