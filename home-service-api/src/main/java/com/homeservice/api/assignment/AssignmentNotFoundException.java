package com.homeservice.api.assignment;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** 404: no such assignment in the current market. */
@ResponseStatus(HttpStatus.NOT_FOUND)
public class AssignmentNotFoundException extends RuntimeException {

	public AssignmentNotFoundException(UUID assignmentId) {
		super("No assignment " + assignmentId + " in the current market");
	}

}
