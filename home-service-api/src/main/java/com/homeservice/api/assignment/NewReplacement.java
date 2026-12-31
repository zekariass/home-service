package com.homeservice.api.assignment;

import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * What staff ask for when they replace an accepted provider ({@code replaceAdminAssignment}): a new
 * assignment to the same slot, in the modes of {@link NewAssignment}.
 * @param lockVersion the lockVersion of the ACCEPTED assignment being replaced, as the caller read it
 */
public record NewReplacement(long lockVersion, UUID providerId, AssignmentMode mode,
		NewAssignment.@Nullable OverrideInput override, @Nullable String note, boolean alsoSms,
		NewAssignment.@Nullable RecordedAcceptance response) {

	public NewReplacement {
		Objects.requireNonNull(providerId, "providerId");
		Objects.requireNonNull(mode, "mode");
	}

	/** The new assignment, to the occurrence and slot of the one it replaces. */
	NewAssignment toAssignment(UUID occurrenceId, UUID slotId) {
		return new NewAssignment(occurrenceId, this.lockVersion, slotId, this.providerId, this.mode, this.override,
				this.note, this.alsoSms, this.response);
	}

}
