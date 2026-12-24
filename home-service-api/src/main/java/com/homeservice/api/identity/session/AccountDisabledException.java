package com.homeservice.api.identity.session;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** The phone was verified, but its account is disabled. Answered with 403. */
@ResponseStatus(code = HttpStatus.FORBIDDEN, reason = "This account is disabled.")
public class AccountDisabledException extends RuntimeException {

	public AccountDisabledException() {
		super("The account is disabled");
	}

}
