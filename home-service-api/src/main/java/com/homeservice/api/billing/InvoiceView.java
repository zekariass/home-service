package com.homeservice.api.billing;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * An invoice (Design §10.11).
 *
 * @param id the invoice's ID
 * @param agreementId the agreement it charges (scheduling module)
 * @param kind a period of the billing schedule, or an additional charge
 * @param status where it is in its lifecycle
 * @param number its number in the market's invoice series, given when it is issued
 * @param payerCustomerId who owes it
 * @param billingScheduleId the billing schedule, for a period invoice
 * @param periodNumber the period, from 0, for a period invoice
 * @param periodStartsOn the first local date of the period, for a period invoice
 * @param periodEndsOn the first local date after the period, for a period invoice
 * @param issuedAt when it was issued
 * @param dueAt when payment is due
 * @param overdueAt when the grace period after the due date ends
 * @param total the sum of its lines
 * @param credited the sum of the credit notes against it
 * @param paid the sum of the payments allocated to it
 * @param balance what is still owed: total less credited less paid; negative when a credit note
 * on a paid invoice leaves money to give back (see open question 6)
 * @param lines its lines, in order
 * @param version the optimistic-lock version
 */
public record InvoiceView(UUID id, UUID agreementId, InvoiceKind kind, InvoiceStatus status, @Nullable String number,
		UUID payerCustomerId, @Nullable UUID billingScheduleId, @Nullable Integer periodNumber,
		@Nullable LocalDate periodStartsOn, @Nullable LocalDate periodEndsOn, @Nullable Instant issuedAt,
		@Nullable Instant dueAt, @Nullable Instant overdueAt, Money total, Money credited, Money paid, Money balance,
		List<InvoiceLineView> lines, long version) {

	public InvoiceView {
		lines = List.copyOf(lines);
	}

	/** The invoice's currency. */
	public String currency() {
		return total.currency();
	}

	/** Without the amounts: an invoice is part of a customer's order and stays out of logs. */
	@Override
	public String toString() {
		return "InvoiceView[id=" + id + ", number=" + number + ", status=" + status + ", lines=" + lines.size() + "]";
	}

}
