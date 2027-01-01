package com.homeservice.api.promotions;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * The checkout's discount panel for one invoice (promotions.yaml InvoiceDiscounts).
 *
 * @param balance what the invoice owes now (its total less credit notes, applied discounts
 * included, and payments)
 * @param held the total of the HELD discounts that are valid now
 * @param amountToPay {@code balance} less {@code held}: what the checkout asks for
 * @param discounts the valid HELD and the APPLIED discounts, oldest first
 * @param creditAvailable the payer's credit that can be held now (not held already); absent when none
 * @param canApplyCode whether the code control should be offered now
 * @param canUseCredit whether the credit control should be offered now: the invoice takes a
 * discount, the payer has credit to hold (or a credit hold to recalculate), no credit is APPLIED, and
 * credit combines with the invoice's codes
 */
public record InvoiceDiscountsView(UUID invoiceId, Money balance, Money held, Money amountToPay,
		List<InvoiceDiscountView> discounts, @Nullable Money creditAvailable, boolean canApplyCode,
		boolean canUseCredit) {

	public InvoiceDiscountsView {
		discounts = List.copyOf(discounts);
	}

	/** Without the amounts. */
	@Override
	public String toString() {
		return "InvoiceDiscountsView[invoiceId=" + invoiceId + ", discounts=" + discounts.size() + "]";
	}

}
