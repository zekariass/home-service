package com.homeservice.api.billing;

import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * One line of an invoice.
 *
 * @param lineNumber its position, from 1
 * @param item what it charges for
 * @param quantity units charged
 * @param unitAmount the amount per unit
 * @param amount {@code unitAmount} times {@code quantity}
 * @param occurrenceId the occurrence it charges, if it is for one
 * @param priceSnapshotId the price snapshot its amount comes from, if any
 */
public record InvoiceLineView(int lineNumber, InvoiceItem item, int quantity, Money unitAmount, Money amount,
		@Nullable UUID occurrenceId, @Nullable UUID priceSnapshotId) {

	/** Without the amounts: an invoice is part of a customer's order and stays out of logs. */
	@Override
	public String toString() {
		return "InvoiceLineView[lineNumber=" + lineNumber + ", item=" + item + ", quantity=" + quantity + "]";
	}

}
