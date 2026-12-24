package com.homeservice.api.billing;

import java.net.URI;
import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A payment attempt (Design §10.1 step 3).
 *
 * @param id the attempt's ID, which is also the merchant reference the gateway knows it by
 * @param intentId the intent it pays
 * @param status where it is in its lifecycle
 * @param method the payment method code
 * @param gateway the gateway that handles it
 * @param idempotencyKey the client's idempotency key
 * @param gatewayTransactionId the gateway's ID for it, once known
 * @param checkoutUrl where the customer completes it, if the gateway gave a hosted checkout page;
 * absent when the customer approves a prompt on their phone
 * @param failureCode the gateway's reason code for a refusal or failure
 * @param confirmedAt when the gateway's confirmed success was recorded
 * @param createdAt when it was started
 * @param version the optimistic-lock version
 */
public record PaymentAttemptView(UUID id, UUID intentId, PaymentAttemptStatus status, String method, String gateway,
		String idempotencyKey, @Nullable String gatewayTransactionId, @Nullable URI checkoutUrl,
		@Nullable String failureCode, @Nullable Instant confirmedAt, Instant createdAt, long version) {

}
