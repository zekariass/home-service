package com.homeservice.api.ledger;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * An open hold on an earning (ledger.yaml, HOLDS). Staff-facing only: a provider sees only that
 * the earning is held (Q7).
 *
 * @param id the hold's ID
 * @param earningId the earning it holds
 * @param kind who holds it
 * @param reference for {@link EarningHoldKind#RECORD}, the record that holds it
 * @param reason for {@link EarningHoldKind#STAFF}, the reason given (never in a log or the audit log)
 * @param placedBy for {@link EarningHoldKind#STAFF}, the staff user who placed it
 * @param placedAt when it was placed
 */
public record EarningHoldView(UUID id, UUID earningId, EarningHoldKind kind, @Nullable LedgerReference reference,
		@Nullable String reason, @Nullable UUID placedBy, Instant placedAt) {

	public EarningHoldView {
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(earningId, "earningId");
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(placedAt, "placedAt");
	}

	/** For logs: IDs and the kind, never the reason. */
	@Override
	public String toString() {
		return "EarningHoldView[id=" + this.id + ", earningId=" + this.earningId + ", kind=" + this.kind + ", reference="
				+ this.reference + "]";
	}

}
