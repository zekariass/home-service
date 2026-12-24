package com.homeservice.api.markets;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The text is not a valid phone number. The API answers 400. The message never contains the
 * number, which is personal data and must not reach the logs.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "Not a valid phone number.")
public class InvalidPhoneNumberException extends RuntimeException {

	public InvalidPhoneNumberException() {
		super("Not a valid phone number");
	}

}
