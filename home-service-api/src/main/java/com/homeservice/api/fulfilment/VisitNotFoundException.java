package com.homeservice.api.fulfilment;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * 404: no visit with this occurrence ID that the caller may see, in the current market. The same
 * answer whether the occurrence exists or not, so an ID never tells.
 */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No such visit.")
public class VisitNotFoundException extends RuntimeException {

	public VisitNotFoundException(UUID occurrenceId) {
		super("No visit " + occurrenceId + " for the caller in the current market");
	}

}
