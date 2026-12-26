package com.homeservice.api.assignment;

import java.util.Objects;

import org.jspecify.annotations.Nullable;

/**
 * Why staff withdraw a candidate or an open offer, or release an accepted provider
 * ({@code cancelAdminAssignment}, {@code releaseAdminAssignment}).
 * @param lockVersion the assignment's lockVersion the caller read
 * @param note an internal staff note, required with OTHER
 */
public record AssignmentEnding(long lockVersion, StaffEndReasonCode reasonCode, @Nullable String note) {

	public AssignmentEnding {
		Objects.requireNonNull(reasonCode, "reasonCode");
		if (reasonCode == StaffEndReasonCode.OTHER && note == null) {
			throw new IllegalArgumentException("Reason OTHER needs a note");
		}
	}

}
