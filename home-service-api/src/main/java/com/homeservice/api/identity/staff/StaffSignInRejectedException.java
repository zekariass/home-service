package com.homeservice.api.identity.staff;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Staff sign-in refused: the credential is not valid, MFA was not used, or there is no active
 * staff user for it. One answer for all (401).
 */
@ResponseStatus(code = HttpStatus.UNAUTHORIZED, reason = "Staff sign-in was refused.")
public class StaffSignInRejectedException extends RuntimeException {

	public StaffSignInRejectedException() {
		super("Staff sign-in refused");
	}

}
