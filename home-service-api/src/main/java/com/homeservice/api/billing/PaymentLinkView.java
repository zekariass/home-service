package com.homeservice.api.billing;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A payment link as staff see it (contract {@code AdminPaymentLink}): never its token or URL.
 * @param version the optimistic-lock version, the contract's {@code lockVersion}
 */
public record PaymentLinkView(UUID id, UUID invoiceId, PaymentLinkStatus status, PaymentLinkOrigin origin,
		@Nullable UUID createdByStaffUserId, Instant createdAt, Instant expiresAt, @Nullable Instant lastOpenedAt,
		@Nullable Instant revokedAt, @Nullable PaymentLinkRevocationReason revocationReason, long version) {

}
