package com.homeservice.api.identity.otp;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * The code could not be verified: wrong, expired, superseded, already used, or the challenge is
 * exhausted or unknown. Deliberately one answer for all of them (401), so a caller learns nothing
 * about which. Transactions that count the failed attempt commit despite this exception
 * ({@code noRollbackFor}).
 */
@ResponseStatus(code = HttpStatus.UNAUTHORIZED, reason = "The code is not valid.")
public class OtpVerificationFailedException extends RuntimeException {

	public OtpVerificationFailedException() {
		super("OTP verification failed");
	}

}
