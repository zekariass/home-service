package com.homeservice.api.billing.payment.gateway;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * Which payment to verify.
 *
 * @param marketCode the market (its credentials)
 * @param merchantReference our reference: the attempt's ID
 * @param gatewayTransactionId the gateway's ID for it, if known
 */
public record GatewayPaymentLookup(String marketCode, UUID merchantReference, @Nullable String gatewayTransactionId) {

	public GatewayPaymentLookup {
		Objects.requireNonNull(marketCode, "marketCode");
		Objects.requireNonNull(merchantReference, "merchantReference");
	}

}
