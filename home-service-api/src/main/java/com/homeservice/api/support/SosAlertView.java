package com.homeservice.api.support;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * An SOS alert as staff see it (support.yaml AdminSosAlert). {@code location} and
 * {@code resolutionNote} are absent for staff without {@link SosPermissions#VIEW_ALERTS}, and the
 * location also when the phone sent none or once it is deleted. No {@code toString} shows them.
 * @param providerId the account's provider record; null when the account has none
 */
public record SosAlertView(UUID id, UUID providerAccountId, @Nullable UUID providerId, @Nullable UUID occurrenceId,
		SosAlertStatus status, Instant raisedAt, @Nullable Instant lastRaisedAt, boolean escalated,
		@Nullable Location location, @Nullable Instant locationRetainedUntil, @Nullable Instant locationDeletedAt,
		@Nullable Instant acknowledgedAt, @Nullable UUID acknowledgedBy, @Nullable Instant resolvedAt,
		@Nullable UUID resolvedBy, @Nullable SosOutcome outcome, @Nullable String resolutionNote,
		@Nullable UUID caseId, long lockVersion) {

	@Override
	public String toString() {
		return "SosAlertView[id=" + this.id + ", status=" + this.status + "]";
	}

	/**
	 * The alert's latest fix, rounded (support.yaml SosLocation).
	 * @param stale the fix was taken more than {@code sosFixStaleAfterMinutes} before it was received
	 */
	public record Location(BigDecimal latitude, BigDecimal longitude, @Nullable Integer accuracyMetres,
			Instant fixedAt, Instant receivedAt, boolean stale) {

		@Override
		public String toString() {
			return "Location[withheld]";
		}

	}

	/** The provider's view of their alert (support.yaml MySosAlert): never the location, outcome, note or who handled it. */
	public record Mine(UUID id, SosAlertStatus status, Instant raisedAt, @Nullable Instant acknowledgedAt,
			@Nullable Instant resolvedAt) {

	}

	/** A raise's answer: the alert, and whether it is new (201) or the open one (200). */
	public record Raised(Mine alert, boolean created) {

	}

	/**
	 * A phone's fix as it arrived; any of it may be missing or out of range, and then the fix is
	 * dropped (support.yaml SosLocationInput). No {@code toString} shows it.
	 */
	public record Fix(@Nullable BigDecimal latitude, @Nullable BigDecimal longitude,
			@Nullable BigDecimal accuracyMetres, @Nullable Instant fixedAt) {

		@Override
		public String toString() {
			return "Fix[withheld]";
		}

	}

	public record Page(List<SosAlertView> items, @Nullable String nextCursor) {

		public Page {
			items = List.copyOf(items);
		}

	}

}
