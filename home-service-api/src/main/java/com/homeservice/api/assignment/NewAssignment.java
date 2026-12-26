package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * What staff ask for when they assign a provider to a team slot ({@code createAdminAssignment}).
 * @param lockVersion the staffing record's lockVersion the caller read
 * @param override the reason for choosing a provider who has flags or is not RECOMMENDED, or null
 * @param note an internal staff note, kept on the assignment only
 * @param alsoSms whether the offer is also announced by SMS (mode OFFER only)
 * @param response how and when the provider agreed (mode RECORD_ACCEPTANCE only, and always)
 */
public record NewAssignment(UUID occurrenceId, long lockVersion, UUID slotId, UUID providerId, AssignmentMode mode,
		@Nullable OverrideInput override, @Nullable String note, boolean alsoSms,
		@Nullable RecordedAcceptance response) {

	public NewAssignment {
		Objects.requireNonNull(occurrenceId, "occurrenceId");
		Objects.requireNonNull(slotId, "slotId");
		Objects.requireNonNull(providerId, "providerId");
		Objects.requireNonNull(mode, "mode");
		if ((mode == AssignmentMode.RECORD_ACCEPTANCE) != (response != null)) {
			throw new IllegalArgumentException("A response is given with RECORD_ACCEPTANCE, and only with it");
		}
		if (alsoSms && mode != AssignmentMode.OFFER) {
			throw new IllegalArgumentException("alsoSms is for OFFER only");
		}
	}

	/** An override reason (Design §15.5); {@code note} is required with OTHER. */
	public record OverrideInput(OverrideReasonCode reasonCode, @Nullable String note) {

		public OverrideInput {
			Objects.requireNonNull(reasonCode, "reasonCode");
			if (reasonCode == OverrideReasonCode.OTHER && note == null) {
				throw new IllegalArgumentException("An override with reason OTHER needs a note");
			}
		}

	}

	/** How and when the provider agreed outside the app. */
	public record RecordedAcceptance(ResponseChannel channel, Instant respondedAt) {

		public RecordedAcceptance {
			Objects.requireNonNull(channel, "channel");
			Objects.requireNonNull(respondedAt, "respondedAt");
			if (channel == ResponseChannel.APP) {
				throw new IllegalArgumentException("Staff record PHONE, SMS or IN_PERSON answers");
			}
		}

	}

}
