package com.homeservice.api.billing;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * The checkout of one invoice (contract {@code Checkout}; file header, "CHECKOUT STATE"), derived on
 * every read from the invoice's balance and the attempts that are not final.
 * @param amountToPay what an attempt pays, when PAYABLE, and when IN_PROGRESS while the invoice owes
 * @param intent the invoice's current single-invoice intent: its open one, else the most recent
 * @param attempts the current intent's attempts and every attempt still not final on an earlier
 * single-invoice intent of the invoice, newest first
 * @param methods the market's methods usable for {@code amountToPay}, in display order
 * @param pollAfter while IN_PROGRESS: when to poll the newest attempt not final
 */
public record CheckoutView(String marketCode, InvoiceView invoice, CheckoutState state,
		@Nullable NotPayableReason notPayableReason, @Nullable Money amountToPay, @Nullable Intent intent,
		List<CheckoutAttemptView> attempts, List<PaymentMethodView> methods, boolean earlierPaymentUnderReview,
		boolean earlierPaymentReversed, @Nullable Duration pollAfter) {

	public CheckoutView {
		attempts = List.copyOf(attempts);
		methods = List.copyOf(methods);
	}

	/** The checkout's payment intent as customers see it. */
	public record Intent(UUID id, PaymentIntentStatus status, Money amount, Instant expiresAt,
			@Nullable Instant paidAt) {

	}

}
