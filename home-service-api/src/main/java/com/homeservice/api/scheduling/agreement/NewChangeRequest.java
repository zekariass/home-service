package com.homeservice.api.scheduling.agreement;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.shared.money.Money;

/**
 * A change request to record with {@link ChangeRequestService#request}, one record per
 * {@link ChangeRequestKind}. Local dates and times are in the agreement's service time zone.
 */
public sealed interface NewChangeRequest {

	/** The kind of request. */
	ChangeRequestKind kind();

	/**
	 * Move an occurrence to a new local start; it keeps its duration.
	 *
	 * @param occurrenceId the occurrence
	 * @param newLocalStart the new start, local to the service location, a whole minute
	 */
	record Reschedule(UUID occurrenceId, LocalDateTime newLocalStart) implements NewChangeRequest {

		public Reschedule {
			Objects.requireNonNull(occurrenceId, "occurrenceId");
			Objects.requireNonNull(newLocalStart, "newLocalStart");
			if (newLocalStart.getSecond() != 0 || newLocalStart.getNano() != 0) {
				throw new IllegalArgumentException("The new start must be a whole minute: " + newLocalStart);
			}
		}

		@Override
		public ChangeRequestKind kind() {
			return ChangeRequestKind.RESCHEDULE;
		}

	}

	/** Skip one occurrence of a plan. */
	record Skip(UUID occurrenceId) implements NewChangeRequest {

		public Skip {
			Objects.requireNonNull(occurrenceId, "occurrenceId");
		}

		@Override
		public ChangeRequestKind kind() {
			return ChangeRequestKind.SKIP;
		}

	}

	/**
	 * Pause a plan: no occurrences from {@code startsOn} to {@code endsOn}, both inclusive.
	 */
	record Pause(UUID agreementId, LocalDate startsOn, LocalDate endsOn) implements NewChangeRequest {

		public Pause {
			Objects.requireNonNull(agreementId, "agreementId");
			Objects.requireNonNull(startsOn, "startsOn");
			Objects.requireNonNull(endsOn, "endsOn");
			if (endsOn.isBefore(startsOn)) {
				throw new IllegalArgumentException("A pause cannot end before it starts: " + startsOn + " to " + endsOn);
			}
		}

		@Override
		public ChangeRequestKind kind() {
			return ChangeRequestKind.PAUSE;
		}

	}

	/**
	 * More time for an occurrence (Design §6.6).
	 *
	 * @param occurrenceId the occurrence
	 * @param extra the extra time, a positive whole number of minutes
	 * @param price what the extra time costs the customer, shown before they approve. From the
	 * pricing rules once they exist (P0.23); until then the caller passes it
	 */
	record Extension(UUID occurrenceId, Duration extra, Money price) implements NewChangeRequest {

		public Extension {
			Objects.requireNonNull(occurrenceId, "occurrenceId");
			Objects.requireNonNull(extra, "extra");
			if (!extra.isPositive() || !extra.equals(Duration.ofMinutes(extra.toMinutes()))) {
				throw new IllegalArgumentException("An extension is a positive whole number of minutes: " + extra);
			}
			Objects.requireNonNull(price, "price");
			if (price.isNegative()) {
				throw new IllegalArgumentException("The price of an extension must not be negative: " + price);
			}
		}

		@Override
		public ChangeRequestKind kind() {
			return ChangeRequestKind.EXTENSION;
		}

	}

	/**
	 * Change the agreement's schedule, and optionally its agreed price.
	 *
	 * @param agreementId the agreement
	 * @param schedule the new rule, of the same shape as the agreement's (see
	 * {@link NewAgreement#schedule()})
	 * @param newAgreedPrice the new agreed price, or {@code null} to keep it. From the pricing
	 * engine once it exists (P0.23)
	 */
	record ScopeChange(UUID agreementId, ScheduleRule schedule, @Nullable Money newAgreedPrice)
			implements NewChangeRequest {

		public ScopeChange {
			Objects.requireNonNull(agreementId, "agreementId");
			Objects.requireNonNull(schedule, "schedule");
			if (newAgreedPrice != null && newAgreedPrice.isNegative()) {
				throw new IllegalArgumentException("The agreed price must not be negative: " + newAgreedPrice);
			}
		}

		@Override
		public ChangeRequestKind kind() {
			return ChangeRequestKind.SCOPE_CHANGE;
		}

	}

	/** The customer asks for another provider on a placement (Design §4.2). */
	record Replacement(UUID agreementId) implements NewChangeRequest {

		public Replacement {
			Objects.requireNonNull(agreementId, "agreementId");
		}

		@Override
		public ChangeRequestKind kind() {
			return ChangeRequestKind.REPLACEMENT;
		}

	}

}
