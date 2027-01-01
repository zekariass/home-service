package com.homeservice.api.communications;

import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * A follow-up task (communications.yaml FollowUpTask). Its next action and completion note are absent
 * once erased. Its {@link #toString} hides them.
 *
 * @param timeZone the market's time zone, in which Admin shows {@code dueAt}
 * @param overdue OPEN and {@code dueAt} has passed
 * @param createdByType STAFF, or SYSTEM for a task another module created
 * @param createdBy the staff user who created it; null for SYSTEM
 * @param lockVersion the version to send back when completing or reassigning it
 */
public record FollowUpTaskView(UUID id, RecordRef record, @Nullable String nextAction, Instant dueAt, ZoneId timeZone,
		UUID ownerId, FollowUpTaskStatus status, boolean overdue, @Nullable UUID sourceContactId, Instant createdAt,
		FollowUpTaskCreatorType createdByType, @Nullable UUID createdBy, @Nullable Instant reassignedAt, @Nullable UUID reassignedBy,
		@Nullable Instant completedAt, @Nullable UUID completedBy, @Nullable String completionNote, long lockVersion) {

	@Override
	public String toString() {
		return "FollowUpTaskView[id=" + this.id + ", record=" + this.record + ", status=" + this.status + ", <hidden>]";
	}

}
