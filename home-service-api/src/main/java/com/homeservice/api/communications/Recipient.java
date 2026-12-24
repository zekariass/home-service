package com.homeservice.api.communications;

import java.util.Objects;
import java.util.UUID;

/**
 * Who a notification is for: a customer or a provider, by ID. Never a phone number, email address
 * or name; the {@link RecipientDirectory} resolves the address when the message is sent.
 *
 * @param type customer or provider
 * @param id the customer's or provider's ID
 */
public record Recipient(RecipientType type, UUID id) {

	public Recipient {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(id, "id");
	}

	public static Recipient customer(UUID customerId) {
		return new Recipient(RecipientType.CUSTOMER, customerId);
	}

	public static Recipient provider(UUID providerId) {
		return new Recipient(RecipientType.PROVIDER, providerId);
	}

}
