package com.homeservice.api.communications;

import java.util.Optional;

/**
 * Port: the address of a recipient on a channel, looked up when a message is sent, never stored by
 * this module. The module that owns contact details implements it (identity and the customer and
 * provider modules); until then the local and test profiles use a fake
 * ({@code home-service.communications.recipient-directory: fake}), and other profiles refuse to
 * start without one.
 * <p>
 * Addresses are personal data: implementations and callers never log them.
 */
public interface RecipientDirectory {

	/**
	 * The recipient's address on the channel: an E.164 phone number for SMS, a push token for push,
	 * an email address for email. Not called for the in-app inbox, whose address is the recipient's
	 * ID.
	 *
	 * @return the address, or empty if the recipient cannot be reached on the channel; the delivery
	 *     then fails with reason {@code no-address}
	 */
	Optional<String> address(Recipient recipient, NotificationChannel channel);

}
