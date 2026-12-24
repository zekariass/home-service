package com.homeservice.api.identity.otp;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/** No channel can deliver codes right now. Answered with 503. */
@ResponseStatus(code = HttpStatus.SERVICE_UNAVAILABLE, reason = "Codes cannot be sent right now.")
public class OtpDeliveryUnavailableException extends RuntimeException {

	public OtpDeliveryUnavailableException() {
		super("No OTP delivery channel is available");
	}

}
