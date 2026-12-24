package com.homeservice.api.billing;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;

/**
 * A confirmed payment and how it is split across invoices ({@link InvoiceService#allocatePayment},
 * Design §10.11: "a payment can be allocated across invoices"). The payment module (P0.28) calls it
 * when a payment succeeds; finance does when a bank transfer pays several invoices.
 *
 * @param paymentId the payment's ID (payment module); a payment is allocated once
 * @param amount the whole payment, already rounded to its currency
 * @param shares the part for each invoice: together exactly the whole payment, one share per
 * invoice
 */
public record PaymentToAllocate(UUID paymentId, Money amount, List<Share> shares) {

	public PaymentToAllocate {
		Objects.requireNonNull(paymentId, "paymentId");
		Objects.requireNonNull(amount, "amount");
		if (!amount.isPositive()) {
			throw new IllegalArgumentException("A payment's amount must be positive");
		}
		shares = List.copyOf(shares);
		if (shares.isEmpty()) {
			throw new IllegalArgumentException("A payment is allocated to at least one invoice");
		}
		Set<UUID> invoices = new HashSet<>();
		Money sum = Money.zero(amount.currency());
		for (Share share : shares) {
			if (!invoices.add(share.invoiceId())) {
				throw new IllegalArgumentException("One share per invoice: " + share.invoiceId());
			}
			sum = sum.plus(share.amount());
		}
		if (!sum.equals(amount)) {
			// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/39, open question 7): what
			// happens to an unallocated remainder (overpayment) is not decided; it is refused.
			throw new IllegalArgumentException("The shares must add up to the whole payment");
		}
	}

	/** A payment for one invoice in full or in part. */
	public static PaymentToAllocate toOne(UUID paymentId, UUID invoiceId, Money amount) {
		return new PaymentToAllocate(paymentId, amount, List.of(new Share(invoiceId, amount)));
	}

	/**
	 * The part of the payment for one invoice.
	 * @param amount positive, at most what the invoice still owes
	 */
	public record Share(UUID invoiceId, Money amount) {

		public Share {
			Objects.requireNonNull(invoiceId, "invoiceId");
			Objects.requireNonNull(amount, "amount");
			if (!amount.isPositive()) {
				throw new IllegalArgumentException("A share must be positive");
			}
		}

	}

	/** Without the amounts. */
	@Override
	public String toString() {
		return "PaymentToAllocate[paymentId=" + paymentId + ", shares=" + shares.size() + "]";
	}

}
