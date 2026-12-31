package com.homeservice.api.assignment;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** 404: the occurrence never had a staffing record and is no longer open (RECORDS). */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class StaffingNotFoundException extends RuntimeException {

	public StaffingNotFoundException(UUID occurrenceId) {
		super("No staffing record of occurrence " + occurrenceId + " in the current market");
	}

}
