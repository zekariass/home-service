package com.homeservice.api.billing;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;

/**
 * Discounts that lower what a checkout asks for (contract promotions.yaml, "MODULE AND
 * DEPENDENCIES", "WHERE A DISCOUNT APPEARS" and "ATTEMPT START ORDER"; Plan P1.Q1). Billing never
 * imports the promotions module: promotions implements this interface, and billing's checkout calls
 * it. With no implementation (a test context without promotions), the checkout uses {@link #NONE}.
 * <p>
 * A HELD discount reserves a promotion code's use (or credit) and lowers the checkout's
 * {@code amountToPay}, but changes no billing record. When a payment attempt starts, billing calls
 * {@link #commitHeld} inside the starting transaction (step 5), and each discount becomes a credit
 * note against the invoice, issued through the {@link CreditNoteIssuer} billing passes in (step 6
 * of LOCK ORDER: the invoice row, then the market's credit-note series). If anything fails, the
 * whole start rolls back.
 */
public interface CheckoutDiscountSource {

	/** No discounts: what billing uses when no module provides them. */
	CheckoutDiscountSource NONE = new CheckoutDiscountSource() {

		@Override
		public HeldDiscounts heldDiscounts(InvoiceView invoice) {
			return HeldDiscounts.none(invoice.currency());
		}

		@Override
		public List<AppliedDiscount> commitHeld(InvoiceView invoice, HeldDiscounts counted, CreditNoteIssuer issuer) {
			if (!counted.discountIds().isEmpty()) {
				throw new HeldDiscountsChangedException("No discount source holds discounts");
			}
			return List.of();
		}

	};

	/**
	 * The invoice's HELD discounts that are valid now, and their total: a plain read that takes no
	 * lock and writes nothing (ATTEMPT START ORDER, step 3). The checkout asks for the invoice's
	 * balance less this total.
	 * @param invoice the invoice as the caller's transaction reads it
	 */
	HeldDiscounts heldDiscounts(InvoiceView invoice);

	/**
	 * Commits the held discounts {@code counted} names, inside billing's attempt-start transaction
	 * (ATTEMPT START ORDER, step 5): the source locks and re-checks each one, issues its credit note
	 * through {@code issuer}, and returns them. Called only when {@code counted} is not empty, after
	 * every check of the start that can refuse it, and never anywhere else.
	 * @param invoice the invoice as the caller's transaction read it before the commit
	 * @throws HeldDiscountsChangedException if a discount is no longer held or no longer valid, or
	 * the valid held discounts are no longer exactly {@code counted}: the start is refused with 409
	 * {@code payment-amount-changed} and rolls back
	 */
	List<AppliedDiscount> commitHeld(InvoiceView invoice, HeldDiscounts counted, CreditNoteIssuer issuer);

	/**
	 * Held discounts of one invoice.
	 * @param discountIds their IDs, in ascending order
	 * @param total their total, in the invoice's currency (zero for none)
	 */
	record HeldDiscounts(List<UUID> discountIds, Money total) {

		public HeldDiscounts {
			discountIds = discountIds.stream().sorted().toList();
			Objects.requireNonNull(total, "total");
		}

		public static HeldDiscounts none(String currency) {
			return new HeldDiscounts(List.of(), Money.zero(currency));
		}

		public boolean isEmpty() {
			return this.discountIds.isEmpty();
		}

		/** Without the amount. */
		@Override
		public String toString() {
			return "HeldDiscounts[discountIds=" + this.discountIds + "]";
		}

	}

	/**
	 * Issues one discount's credit note against the invoice being paid, in the attempt start's
	 * transaction (billing's {@link InvoiceService#issueCreditNote}).
	 */
	@FunctionalInterface
	interface CreditNoteIssuer {

		/**
		 * @param reason the discount's credit-note reason
		 * @param amount positive, aligned to the invoice's currency, at most what it still owes
		 */
		CreditNoteView issue(CreditNoteReason reason, Money amount);

	}

	/** A discount that became a credit note. */
	record AppliedDiscount(UUID discountId, UUID creditNoteId) {

	}

	/**
	 * The held discounts changed since the checkout counted them (409 {@code payment-amount-changed}
	 * at the attempt start). The message names IDs and statuses only.
	 */
	class HeldDiscountsChangedException extends RuntimeException {

		public HeldDiscountsChangedException(String message) {
			super(message);
		}

	}

}
