package com.homeservice.api.training;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A practical sign-off that is not the provider's, or none (404). */
@ResponseStatus(code = HttpStatus.NOT_FOUND, reason = "No practical sign-off with this ID.")
public class PracticalSignOffNotFoundException extends RuntimeException {

	public PracticalSignOffNotFoundException(UUID signOffId) {
		super("No practical sign-off " + signOffId);
	}

}
