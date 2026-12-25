package com.homeservice.api.billing;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A payment attempt as the customer sees it (contract {@code CustomerPaymentAttempt}).
 * {@code checkoutUrl} and {@code phoneNumberMasked} are set only for the channel that started it, and
 * never in a status-only read.
 * @param failureReason why it failed, when {@code FAILED}
 */
public record CheckoutAttemptView(UUID id, PaymentAttemptStatus status, String method,
		PaymentCustomerAction customerAction, Money amount, @Nullable URI checkoutUrl,
		@Nullable String phoneNumberMasked, @Nullable Instant customerActionExpiresAt,
		@Nullable PaymentFailureReason failureReason, Instant createdAt, @Nullable Instant confirmedAt,
		PaymentAttemptChannel channel) {

	/** Without the checkout URL and the masked number: they stay out of logs. */
	@Override
	public String toString() {
		return "CheckoutAttemptView[id=" + this.id + ", status=" + this.status + ", method=" + this.method + "]";
	}

}
