package com.homeservice.api.assignment;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The occurrence has no team slot with this ID (in this market). Answered with 404. */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "The occurrence has no slot with this ID.")
public class SlotNotFoundException extends RuntimeException {

	public SlotNotFoundException(UUID occurrenceId, UUID slotId) {
		super("Occurrence " + occurrenceId + " has no slot " + slotId);
	}

}
