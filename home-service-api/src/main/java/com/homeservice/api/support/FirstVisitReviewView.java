package com.homeservice.api.support;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.support.MeetAndGreetView.StaffAction;
import com.homeservice.api.support.MeetAndGreetView.StaffNote;
import com.homeservice.api.support.MeetAndGreetView.StatusChange;

/**
 * A first-visit review as staff see it (support.yaml AdminFirstVisitReview). {@code notes} is null
 * unless the caller asked for them with the permission to read them ({@code getAdminFirstVisitReview});
 * summaries have no history.
 * @param overdue PENDING and past {@code dueBy}
 */
public record FirstVisitReviewView(UUID id, FirstVisitReviewStatus status, UUID occurrenceId, UUID assignmentId,
		UUID providerId, UUID customerId, String serviceCode, String categoryCode, int visitNumber,
		Instant visitStartsAt, Instant visitEndsAt, Instant dueBy, boolean overdue, @Nullable Finding finding,
		@Nullable Decision decision, List<StatusChange> history, @Nullable List<StaffNote> notes, Instant createdAt,
		Instant updatedAt, long lockVersion) {

	/** The latest finding; {@code performedBy} made the visit or the call. */
	public record Finding(FirstVisitReviewMethod method, FirstVisitReviewResult result, Instant performedAt,
			UUID performedBy, StaffAction recorded) {

	}

	/** The officer's latest decision. */
	public record Decision(FirstVisitReviewDecision decision, StaffAction decided) {

	}

	/** A page of reviews, with the cursor of the next one when there is more. */
	public record Page(List<FirstVisitReviewView> items, @Nullable String nextCursor) {

	}

	/** The finding input (support.yaml FirstVisitReviewFindingInput). */
	public record FindingInput(FirstVisitReviewMethod method, FirstVisitReviewResult result, Instant performedAt,
			UUID performedBy, @Nullable String note) {

		@Override
		public String toString() {
			return "FindingInput[method=" + this.method + ", result=" + this.result + "]";
		}

	}

}
