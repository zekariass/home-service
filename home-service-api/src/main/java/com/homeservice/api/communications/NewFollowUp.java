package com.homeservice.api.communications;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A follow-up task to create (communications.yaml ContactFollowUpInput, FollowUpTaskInput). "Follow-up
 * tomorrow" is Admin's shortcut: it fills in {@code dueAt} on the next day in the market's time zone;
 * the server never guesses one. Its {@link #toString} hides the next action.
 *
 * @param ownerId the staff user who owns it; the caller when null
 */
public record NewFollowUp(String nextAction, Instant dueAt, @Nullable UUID ownerId) {

	public NewFollowUp {
		Objects.requireNonNull(nextAction, "nextAction");
		// Stored as PostgreSQL timestamptz, to the microsecond: a retry is compared with the stored value.
		dueAt = Objects.requireNonNull(dueAt, "dueAt").truncatedTo(ChronoUnit.MICROS);
	}

	@Override
	public String toString() {
		return "NewFollowUp[dueAt=" + this.dueAt + ", ownerId=" + this.ownerId + ", <hidden>]";
	}

}
