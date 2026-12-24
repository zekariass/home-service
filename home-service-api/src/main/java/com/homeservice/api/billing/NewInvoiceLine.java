package com.homeservice.api.billing;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A line of an additional invoice ({@link InvoiceService#createDraft}): {@code quantity} times
 * {@code unitAmount}, which the backend calculated (for example from the overtime policy and a
 * price snapshot). Amounts are already rounded to the currency's precision.
 *
 * @param item what it charges for
 * @param quantity units, from 1
 * @param unitAmount the amount per unit, not negative
 * @param occurrenceId the occurrence it charges, if it is for one
 * @param priceSnapshotId the price snapshot its amount comes from, if any
 */
public record NewInvoiceLine(InvoiceItem item, int quantity, Money unitAmount, @Nullable UUID occurrenceId,
		@Nullable UUID priceSnapshotId) {

	public NewInvoiceLine {
		Objects.requireNonNull(item, "item");
		if (quantity < 1) {
			throw new IllegalArgumentException("A line's quantity is at least 1: " + quantity);
		}
		Objects.requireNonNull(unitAmount, "unitAmount");
		if (unitAmount.isNegative()) {
			throw new IllegalArgumentException("A line's unit amount cannot be negative");
		}
	}

	/** One unit of {@code item} at {@code amount}. */
	public static NewInvoiceLine of(InvoiceItem item, Money amount) {
		return new NewInvoiceLine(item, 1, amount, null, null);
	}

}
