package com.homeservice.api.booking;

import java.util.Objects;
import java.util.UUID;

/**
 * Who receives the service, if not the payer (Design §6.1 "book for someone else", §6.9).
 * Personal data: never logged; {@link #toString} leaves the values out.
 * <p>
 * OPEN-QUESTION (P1.A0-C, Q14, https://github.com/zekariass/home-service/issues/72): the agreement needs a recipient customer ID, and a contact has no
 * account. Placeholder: the agreement's recipient is the payer, and a contact stays on the request
 * for the visit notifications.
 */
public sealed interface Recipient permits Recipient.Contact, Recipient.Account {

	/**
	 * Someone with no account of their own, reached at this number.
	 * @param name their name
	 * @param phoneNumber their number in E.164 format
	 */
	record Contact(String name, String phoneNumber) implements Recipient {

		public Contact {
			Objects.requireNonNull(name, "name");
			Objects.requireNonNull(phoneNumber, "phoneNumber");
		}

		@Override
		public String toString() {
			return "Recipient.Contact[...]";
		}

	}

	/**
	 * A recipient with their own customer account in the market.
	 * @param customerId their identity account ID
	 */
	record Account(UUID customerId) implements Recipient {

		public Account {
			Objects.requireNonNull(customerId, "customerId");
		}

	}

}
