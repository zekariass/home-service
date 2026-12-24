package com.homeservice.api.identity;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** A staff user tried to approve or reject their own request (maker-checker). Answered with 403. */
@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "The maker of a request cannot decide it.")
public class MakerCannotDecideException extends RuntimeException {

	public MakerCannotDecideException() {
		super("The maker of an approval request cannot decide it");
	}

}
