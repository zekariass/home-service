package com.homeservice.api.billing.payment.gateway;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * The gateway's answer to a refund request.
 *
 * @param status the refund's state at the gateway
 * @param gatewayRefundId the gateway's ID for the refund, if it gave one
 */
public record GatewayRefundResult(GatewayPaymentStatus status, @Nullable String gatewayRefundId) {

	public GatewayRefundResult {
		Objects.requireNonNull(status, "status");
	}

}
