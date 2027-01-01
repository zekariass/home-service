package com.homeservice.api.support.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.homeservice.api.support.SosAlertStatus;
import com.homeservice.api.support.SosAlertView;
import com.homeservice.api.support.SosOutcome;

/**
 * The request and response bodies of support.yaml's SOS operations. The coordinates and the
 * resolution note never appear in a {@code toString}.
 */
final class SosMessages {

	private SosMessages() {
	}

	/**
	 * support.yaml SosAlertInput. Every field is optional and nothing in it is validated here: the
	 * service drops what it cannot use, so a raise is never refused for what it holds.
	 */
	record SosAlertInput(@Nullable SosLocationInput location, @Nullable UUID occurrenceId) {

		SosAlertView.@Nullable Fix fix() {
			SosLocationInput given = this.location;
			return (given == null) ? null
					: new SosAlertView.Fix(given.latitude(), given.longitude(), given.accuracyMetres(), given.fixedAt());
		}

		@Override
		public String toString() {
			return "SosAlertInput[withheld]";
		}

	}

	/** support.yaml SosLocationInput: not range-checked, so a bad fix is dropped, never refused. */
	record SosLocationInput(@Nullable BigDecimal latitude, @Nullable BigDecimal longitude,
			@Nullable BigDecimal accuracyMetres, @Nullable Instant fixedAt) {

		@Override
		public String toString() {
			return "SosLocationInput[withheld]";
		}

	}

	/** booking.yaml LockVersionInput. */
	record LockVersionInput(@NotNull @Min(0) Long lockVersion) {

	}

	/**
	 * support.yaml AdminSosResolutionInput. The handler does not validate it with {@code @Valid}: a
	 * missing outcome is a 422 (the transition table's guard), not a 400; the annotations are the
	 * contract's limits, checked by hand.
	 */
	record AdminSosResolutionInput(@NotNull @Min(0) Long lockVersion, @NotNull SosOutcome outcome,
			@Nullable @Size(min = 1, max = 500) String note, @Nullable UUID caseId) {

		@Override
		public String toString() {
			return "AdminSosResolutionInput[lockVersion=" + this.lockVersion + ", outcome=" + this.outcome + "]";
		}

	}

	/** support.yaml MySosAlert. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record MySosAlertResponse(UUID id, SosAlertStatus status, Instant raisedAt, @Nullable Instant acknowledgedAt,
			@Nullable Instant resolvedAt) {

		static MySosAlertResponse from(SosAlertView.Mine mine) {
			return new MySosAlertResponse(mine.id(), mine.status(), mine.raisedAt(), mine.acknowledgedAt(),
					mine.resolvedAt());
		}

	}

	/** support.yaml SosLocation. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record SosLocationResponse(BigDecimal latitude, BigDecimal longitude, @Nullable Integer accuracyMetres,
			Instant fixedAt, Instant receivedAt, boolean stale) {

		@Override
		public String toString() {
			return "SosLocationResponse[withheld]";
		}

	}

	/** support.yaml AdminSosAlert. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminSosAlertResponse(UUID id, @Nullable UUID providerId, @Nullable UUID occurrenceId, SosAlertStatus status,
			Instant raisedAt, @Nullable Instant lastRaisedAt, boolean escalated, @Nullable SosLocationResponse location,
			@Nullable Instant locationRetainedUntil, @Nullable Instant locationDeletedAt,
			@Nullable Instant acknowledgedAt, @Nullable UUID acknowledgedBy, @Nullable Instant resolvedAt,
			@Nullable UUID resolvedBy, @Nullable SosOutcome outcome, @Nullable String resolutionNote,
			@Nullable UUID caseId, long lockVersion) {

		static AdminSosAlertResponse from(SosAlertView view) {
			SosAlertView.Location location = view.location();
			return new AdminSosAlertResponse(view.id(), view.providerId(), view.occurrenceId(), view.status(),
					view.raisedAt(), view.lastRaisedAt(), view.escalated(),
					(location == null) ? null
							: new SosLocationResponse(location.latitude(), location.longitude(),
									location.accuracyMetres(), location.fixedAt(), location.receivedAt(),
									location.stale()),
					view.locationRetainedUntil(), view.locationDeletedAt(), view.acknowledgedAt(),
					view.acknowledgedBy(), view.resolvedAt(), view.resolvedBy(), view.outcome(), view.resolutionNote(),
					view.caseId(), view.lockVersion());
		}

		@Override
		public String toString() {
			return "AdminSosAlertResponse[id=" + this.id + ", status=" + this.status + "]";
		}

	}

	/** support.yaml AdminSosAlertPage. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record AdminSosAlertPageResponse(List<AdminSosAlertResponse> items, int pollAfterSeconds,
			@Nullable String nextCursor) {

		static AdminSosAlertPageResponse from(SosAlertView.Page page, int pollAfterSeconds) {
			return new AdminSosAlertPageResponse(page.items().stream().map(AdminSosAlertResponse::from).toList(),
					pollAfterSeconds, page.nextCursor());
		}

	}

}
