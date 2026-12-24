package com.homeservice.api.billing.payment.gateway;

import java.util.Objects;
import java.util.UUID;

import com.homeservice.api.shared.money.Money;

/**
 * What the gateway is asked to collect. Carries no personal data: the gateway's hosted checkout or
 * mobile-money prompt collects what it needs from the customer.
 *
 * @param marketCode the market (its credentials)
 * @param merchantReference our reference for the payment: the attempt's ID
 * @param idempotencyKey the gateway idempotency key: the same for every retry of one attempt
 * @param method the payment method code, from the market's configuration
 * @param amount the exact amount, rounded to its currency
 */
public record GatewayPaymentRequest(String marketCode, UUID merchantReference, String idempotencyKey, String method,
		Money amount) {

	public GatewayPaymentRequest {
		Objects.requireNonNull(marketCode, "marketCode");
		Objects.requireNonNull(merchantReference, "merchantReference");
		Objects.requireNonNull(idempotencyKey, "idempotencyKey");
		Objects.requireNonNull(method, "method");
		Objects.requireNonNull(amount, "amount");
	}

	/** Without the amount. */
	@Override
	public String toString() {
		return "GatewayPaymentRequest[marketCode=" + marketCode + ", merchantReference=" + merchantReference
				+ ", method=" + method + "]";
	}

}
