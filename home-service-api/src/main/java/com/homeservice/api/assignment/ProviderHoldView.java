package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A hold on a provider's time (assignment.yaml AdminProviderHold, HOLDS). IDs, codes and instants
 * only.
 *
 * @param ownerId the opaque ID of what holds the time: the booking offer's ID for OFFER_VERSION
 * @param offerVersion the booking offer version, for OFFER_VERSION
 * @param startsAt the start of the job's time
 * @param endsAt the end of the job's time
 * @param blockedUntil {@code endsAt} plus the travel buffer the hold was placed with (Q11)
 * @param expiresAt when the hold ends by itself
 * @param endedAt when it stopped holding the time, if it has
 * @param endReason why it was released, if it was ({@link HoldReleaseReason}), as a code
 */
public record ProviderHoldView(UUID id, UUID providerId, ProviderHoldOwnerType ownerType, UUID ownerId,
		@Nullable Integer offerVersion, ProviderHoldStatus status, Instant startsAt, Instant endsAt,
		Instant blockedUntil, Instant expiresAt, @Nullable Instant endedAt, @Nullable String endReason) {
}
