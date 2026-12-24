package com.homeservice.api.identity.otp;

/**
 * The sender when no SMS channel exists (the default outside local and test, until P0.14 and
 * P1.G2): every request for a code is answered with 503, before any challenge is created.
 */
public class DisabledOtpSender implements OtpSender {

	@Override
	public void send(OtpMessage message) {
		throw new OtpDeliveryUnavailableException();
	}

	@Override
	public boolean isAvailable() {
		return false;
	}

}
