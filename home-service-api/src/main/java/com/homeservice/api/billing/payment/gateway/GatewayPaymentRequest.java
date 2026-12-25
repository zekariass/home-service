package com.homeservice.api.billing.payment.gateway;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * What the gateway is asked to collect. Carries no personal data except, for a mobile-money prompt,
 * the phone number to prompt, which the customer gave for this attempt: the adapter passes it to
 * the gateway and never stores or logs it, and {@link #toString} leaves it out.
 *
 * @param marketCode the market (its credentials)
 * @param merchantReference our reference for the payment: the attempt's ID
 * @param idempotencyKey the gateway idempotency key: the same for every retry of one attempt
 * @param method the payment method code, from the market's configuration
 * @param amount the exact amount, rounded to its currency
 * @param phoneNumber the E.164 number to prompt, for a method that needs one
 */
public record GatewayPaymentRequest(String marketCode, UUID merchantReference, String idempotencyKey, String method,
		Money amount, @Nullable String phoneNumber) {

	/** A request without a phone number. */
	public GatewayPaymentRequest(String marketCode, UUID merchantReference, String idempotencyKey, String method,
			Money amount) {
		this(marketCode, merchantReference, idempotencyKey, method, amount, null);
	}

	public GatewayPaymentRequest {
		Objects.requireNonNull(marketCode, "marketCode");
		Objects.requireNonNull(merchantReference, "merchantReference");
		Objects.requireNonNull(idempotencyKey, "idempotencyKey");
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(amount, "amount");
	}

	/** Without the amount or the phone number. */
	@Override
	public String toString() {
		return "GatewayPaymentRequest[marketCode=" + marketCode + ", merchantReference=" + merchantReference
				+ ", method=" + method + "]";
	}

}
