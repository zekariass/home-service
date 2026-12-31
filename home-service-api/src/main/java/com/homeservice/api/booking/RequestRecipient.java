package com.homeservice.api.booking;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * Who receives the service of an offer's request, without their contact details (Design §6.1 "book
 * for someone else", §6.9): for the modules that hold the agreement made from the offer and apply
 * recipient-only rules (fulfilment.yaml, Q19: only the recipient receives the check-in code).
 * <p>
 * OPEN-QUESTION (P1.A0-C, Q14, https://github.com/zekariass/home-service/issues/72): the agreement's
 * recipient is the payer for now ({@link Recipient}), so a caller compares this with the agreement.
 * @param kind whether the payer receives the service, another account, or a contact without one
 * @param customerId the recipient's identity account ID, for {@link Kind#ACCOUNT} only
 */
public record RequestRecipient(Kind kind, @Nullable UUID customerId) {

	public RequestRecipient {
		Objects.requireNonNull(kind, "kind");
		if ((kind == Kind.ACCOUNT) != (customerId != null)) {
			throw new IllegalArgumentException("customerId is given for an ACCOUNT recipient only");
		}
	}

	static RequestRecipient of(@Nullable Recipient recipient) {
		return switch (recipient) {
			case null -> new RequestRecipient(Kind.PAYER, null);
			case Recipient.Account account -> new RequestRecipient(Kind.ACCOUNT, account.customerId());
			case Recipient.Contact _ -> new RequestRecipient(Kind.CONTACT, null);
		};
	}

	/** Who receives the service. */
	public enum Kind {

		/** The payer themselves: the request names no recipient. */
		PAYER,

		/** Another customer with their own account in the market. */
		ACCOUNT,

		/** Someone without an account, reached through a contact on the request. */
		CONTACT

	}

}
