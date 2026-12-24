package com.homeservice.api.billing.payment.gateway;

import java.net.URI;

import org.jspecify.annotations.Nullable;

/**
 * The gateway started the payment.
 *
 * @param gatewayTransactionId the gateway's own ID for it, if it gave one now
 * @param checkoutUrl where the customer completes the payment (hosted checkout), or null when the
 * customer approves it on their phone (mobile-money prompt)
 */
public record GatewayCheckout(@Nullable String gatewayTransactionId, @Nullable URI checkoutUrl) {

}
