package com.homeservice.api.billing.payment.gateway;

import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;

/**
 * A refund to ask the gateway for (an interface hook; the refund flow is not built yet).
 *
 * @param marketCode the market (its credentials)
 * @param merchantReference the refunded payment's reference (the attempt's ID)
 * @param refundReference our reference for the refund, also its idempotency key
 * @param amount how much, at most the payment
 */
public record GatewayRefundRequest(String marketCode, UUID merchantReference, UUID refundReference, Money amount) {

	public GatewayRefundRequest {
		Objects.requireNonNull(marketCode, "marketCode");
		Objects.requireNonNull(merchantReference, "merchantReference");
		Objects.requireNonNull(refundReference, "refundReference");
		Objects.requireNonNull(amount, "amount");
	}

}
