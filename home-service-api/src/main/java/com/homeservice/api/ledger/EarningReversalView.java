package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A request to reverse an earning and its decision (ledger.yaml, REVERSAL: maker-checker).
 * Staff-facing only: the reason and the note are never shown to the provider, logged or audited.
 *
 * @param id the request's ID
 * @param earningId the earning
 * @param status where the request is
 * @param reason the maker's reason
 * @param requestedBy the maker, a staff user
 * @param requestedAt when it was requested
 * @param decidedBy the checker, never the maker
 * @param decidedAt when it was decided
 * @param note the checker's note, if any
 */
public record EarningReversalView(UUID id, UUID earningId, EarningReversalStatus status, String reason,
		UUID requestedBy, Instant requestedAt, @Nullable UUID decidedBy, @Nullable Instant decidedAt,
		@Nullable String note, long version) {

	public EarningReversalView {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(earningId, "earningId");
		Objects.requireNonNull(status, "status");
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(requestedBy, "requestedBy");
		Objects.requireNonNull(requestedAt, "requestedAt");
	}

	/** For logs: IDs and the status, never the text. */
	@Override
	public String toString() {
		return "EarningReversalView[id=" + this.id + ", earningId=" + this.earningId + ", status=" + this.status + "]";
	}

}
