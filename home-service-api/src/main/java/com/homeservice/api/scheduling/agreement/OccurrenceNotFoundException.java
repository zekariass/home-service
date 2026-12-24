package com.homeservice.api.scheduling.agreement;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The current market has no occurrence with the requested ID. The API answers 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The market has no occurrence with this ID.")
public class OccurrenceNotFoundException extends RuntimeException {

	public OccurrenceNotFoundException(UUID occurrenceId) {
		super("No occurrence " + occurrenceId + " in the current market");
	}

}
