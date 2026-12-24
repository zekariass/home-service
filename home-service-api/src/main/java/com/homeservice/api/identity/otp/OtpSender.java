package com.homeservice.api.identity.otp;

/**
 * Delivers a one-time code to a phone. Called inside the transaction that creates the challenge:
 * an implementation either hands the message to a durable queue in the same transaction (the
 * outbox, once P0.10 and P0.14 exist) or fails, which rolls the challenge back.
 * <p>
 * Implementations never log the phone number or the code.
 */
public interface OtpSender {

	/** @throws OtpDeliveryUnavailableException (503) if codes cannot be sent */
	void send(OtpMessage message);

}
