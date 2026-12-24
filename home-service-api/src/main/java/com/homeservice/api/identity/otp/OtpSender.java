package com.homeservice.api.identity.otp;

/**
 * Delivers a one-time code to a phone. Called after the transaction that creates the challenge has
 * committed, so a slow gateway holds no lock. A failure reaches the caller, whose challenge then
 * exists unsent and can be replaced after the resend interval.
 * <p>
 * Implementations never log the phone number or the code.
 */
public interface OtpSender {

	/** @throws OtpDeliveryUnavailableException (503) if codes cannot be sent */
	void send(OtpMessage message);

	/** Whether codes can be sent at all; checked before a challenge is created. */
	default boolean isAvailable() {
		return true;
	}

}
