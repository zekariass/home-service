package com.homeservice.api.promotions;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * One discount on an invoice (promotions.yaml InvoiceDiscount for the payer, AdminInvoiceDiscount
 * for staff). {@code amount} is positive: what it takes off. Funded by the platform, always.
 *
 * @param code the promotion code, for a PROMOTION_CODE discount
 * @param names the promotion's names, for a PROMOTION_CODE discount
 * @param heldUntil when its hold lapses (shown while HELD)
 * @param creditNoteId billing's credit note, once APPLIED
 * @param creditNoteNumber its number in the market's credit-note series, once APPLIED
 * @param grantIds the grants a SERVICE_CREDIT discount reserves (or spent), in ascending ID
 */
public record InvoiceDiscountView(UUID id, UUID invoiceId, UUID payerCustomerId, InvoiceDiscountKind kind,
		InvoiceDiscountStatus status, @Nullable UUID promotionId, @Nullable String code, List<PromotionName> names,
		Money amount, @Nullable DiscountCap cappedBy, Instant heldUntil, @Nullable UUID creditNoteId,
		@Nullable String creditNoteNumber, @Nullable DiscountReleaseReason releaseReason, List<UUID> grantIds,
		Instant createdAt) {

	public InvoiceDiscountView {
		names = List.copyOf(names);
		grantIds = List.copyOf(grantIds);
	}

	/** Without the amount and code: a discount is part of a customer's order. */
	@Override
	public String toString() {
		return "InvoiceDiscountView[id=" + id + ", kind=" + kind + ", status=" + status + "]";
	}

}
