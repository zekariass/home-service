package com.homeservice.api.ledger;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * The business record a ledger transaction is about (Design §10.8: entries reference the order,
 * visit, placement or payment), for example {@code billing.payment} and the payment's ID. It also
 * identifies the business event for idempotency: a posting rule applied twice to the same
 * reference creates one transaction.
 *
 * @param type the kind of record, {@code <module>.<record>} in lower case, for example
 * {@code billing.payment} or {@code scheduling.occurrence}
 * @param id the record's ID
 */
public record LedgerReference(String type, UUID id) {

	private static final Pattern TYPE = Pattern.compile("[a-z][a-z0-9]*([._-][a-z0-9]+)*");

	public LedgerReference {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(id, "id");
		if (!TYPE.matcher(type).matches()) {
			throw new IllegalArgumentException(
					"Reference type must be lower case with dots, for example 'billing.payment': " + type);
		}
	}

	public static LedgerReference of(String type, UUID id) {
		return new LedgerReference(type, id);
	}

	@Override
	public String toString() {
		return this.type + ":" + this.id;
	}

}
