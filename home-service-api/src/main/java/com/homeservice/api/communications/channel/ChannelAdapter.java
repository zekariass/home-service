package com.homeservice.api.communications.channel;

import com.homeservice.api.communications.NotificationChannel;

/**
 * Sends messages on one channel through one provider: the SMS gateway, the push service, the email
 * service or the in-app inbox. Exactly one adapter bean per channel is active, chosen with
 * {@code home-service.communications.channels.<channel>.adapter}.
 * <p>
 * <b>Contract.</b> {@link #send} is called after the delivery and its attempt are committed, outside
 * any lock, once per attempt. It passes {@link OutboundMessage#idempotencyKey()} (the delivery's ID,
 * the same on every attempt) to the provider. It returns a {@link SendResult} for every outcome it
 * knows; it throws only when it does not know whether the provider took the message (a timeout, a
 * dropped connection). It sets a client timeout well below
 * {@code home-service.communications.delivery.claim-lease}.
 * <p>
 * An adapter never logs the address, subject or body: they are personal data.
 */
public interface ChannelAdapter {

	/** The channel this adapter sends on. */
	NotificationChannel channel();

	/**
	 * Whether the provider drops a second message with the same idempotency key. Only then is an
	 * attempt whose outcome is unknown repeated; otherwise such a delivery fails with reason
	 * {@code outcome-unknown}, for a person to check, rather than risk a second message.
	 */
	boolean deduplicatesRepeats();

	/**
	 * Sends one message.
	 *
	 * @return the provider's answer
	 * @throws RuntimeException only when the outcome is unknown
	 */
	SendResult send(OutboundMessage message);

}
