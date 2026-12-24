package com.homeservice.api.identity.session;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * A valid phone number that may not sign in, for example a fixed line that cannot receive the
 * code. The API answers 400. The message never contains the number.
 */
@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "This phone number cannot be used to sign in.")
public class PhoneNumberNotAcceptedException extends RuntimeException {

	public PhoneNumberNotAcceptedException() {
		super("This phone number cannot be used to sign in");
	}

}
