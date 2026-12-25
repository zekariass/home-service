package com.homeservice.api.billing;

import java.util.UUID;

/**
 * The payment link a request's token names, and its market, which the request then acts in
 * ({@link PaymentLinkService#resolve}). Holds no token.
 */
public record PaymentLinkAccess(UUID linkId, UUID marketId) {

}
