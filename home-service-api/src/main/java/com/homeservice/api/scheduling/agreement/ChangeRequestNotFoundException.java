package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no change request with the requested ID. The API answers 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The market has no change request with this ID.")
public class ChangeRequestNotFoundException extends RuntimeException {

	public ChangeRequestNotFoundException(UUID changeRequestId) {
		super("No change request " + changeRequestId + " in the current market");
	}

}
