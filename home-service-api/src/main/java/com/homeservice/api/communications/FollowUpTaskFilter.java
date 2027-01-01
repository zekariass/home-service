package com.homeservice.api.communications;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The filters of the follow-up task list (communications.yaml {@code listAdminFollowUpTasks}).
 * @param ownerId only tasks of this owner, when set
 * @param record only tasks of this record, when set
 * @param statuses only tasks in these statuses (OPEN when the caller gave none)
 * @param overdueOnly only OPEN tasks whose {@code dueAt} has passed
 */
public record FollowUpTaskFilter(@Nullable UUID ownerId, @Nullable RecordRef record, Set<FollowUpTaskStatus> statuses,
		boolean overdueOnly) {

	public FollowUpTaskFilter {
		Objects.requireNonNull(statuses, "statuses");
		statuses = statuses.isEmpty() ? Set.of(FollowUpTaskStatus.OPEN) : Set.copyOf(statuses);
	}

}
