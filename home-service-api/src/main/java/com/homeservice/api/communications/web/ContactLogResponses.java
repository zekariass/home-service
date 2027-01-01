package com.homeservice.api.communications.web;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import com.homeservice.api.communications.ContactChannel;
import com.homeservice.api.communications.ContactDirection;
import com.homeservice.api.communications.ContactOutcome;
import com.homeservice.api.communications.ContactPage;
import com.homeservice.api.communications.ContactParticipantType;
import com.homeservice.api.communications.ContactView;
import com.homeservice.api.communications.FollowUpTaskCreatorType;
import com.homeservice.api.communications.FollowUpTaskPage;
import com.homeservice.api.communications.FollowUpTaskStatus;
import com.homeservice.api.communications.FollowUpTaskView;
import com.homeservice.api.communications.RecordRef;
import com.homeservice.api.communications.TimelineItemKind;
import com.homeservice.api.communications.TimelineItemView;
import com.homeservice.api.communications.TimelinePage;
import com.homeservice.api.shared.statemachine.ActorType;

/** The response bodies of communications.yaml's contact log operations; absent values are left out. */
final class ContactLogResponses {

	private ContactLogResponses() {
	}

	/**
	 * Contract schema {@code RecordType}: the record types a contact, task or timeline names. The one
	 * list of them: a request naming any other type is a 400, so every stored contact and task has one.
	 */
	enum RecordType {

		BOOKING_REQUEST("booking.request"), SCHEDULING_AGREEMENT("scheduling.agreement"),
		SCHEDULING_OCCURRENCE("scheduling.occurrence"), ASSIGNMENT_ASSIGNMENT("assignment.assignment"),
		BILLING_INVOICE("billing.invoice"), PROVIDER_PROVIDER("provider.provider"),
		CUSTOMER_CUSTOMER("customer.customer"), SUPPORT_CASE("support.case");

		private final String code;

		RecordType(String code) {
			this.code = code;
		}

		@JsonValue
		String code() {
			return this.code;
		}

		static Optional<RecordType> find(String code) {
			for (RecordType type : values()) {
				if (type.code.equals(code)) {
					return Optional.of(type);
				}
			}
			return Optional.empty();
		}

		/** A stored record's type, which a request checked with {@link #find}. */
		static RecordType of(String code) {
			return find(code).orElseThrow(() -> new IllegalStateException("Not a contract record type: " + code));
		}

	}

	/** Contract schema {@code RecordRef}. */
	record RecordRefResponse(RecordType recordType, UUID recordId) {

		static RecordRefResponse from(RecordRef record) {
			return new RecordRefResponse(RecordType.of(record.recordType()), record.recordId());
		}

	}

	/** Contract schema {@code TimelineItem.record}: any record type of the status history. */
	record TimelineRecordResponse(String recordType, UUID recordId) {

		static TimelineRecordResponse from(RecordRef record) {
			return new TimelineRecordResponse(record.recordType(), record.recordId());
		}

	}

	/** Contract schema {@code ContactParticipant}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ParticipantResponse(ContactParticipantType type, @Nullable UUID id) {

	}

	/** Contract schema {@code Contact}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ContactResponse(UUID id, RecordRefResponse record, ContactChannel channel,
			@Nullable ContactDirection direction, @Nullable ParticipantResponse participant,
			@Nullable ContactOutcome outcome, Instant occurredAt, Instant recordedAt, UUID recordedBy,
			@Nullable String summary, @Nullable UUID statusHistoryEntryId, @Nullable UUID followUpTaskId) {

		static ContactResponse from(ContactView contact) {
			ContactParticipantType type = contact.participantType();
			return new ContactResponse(contact.id(), RecordRefResponse.from(contact.record()), contact.channel(),
					contact.direction(), (type != null) ? new ParticipantResponse(type, contact.participantId()) : null,
					contact.outcome(), contact.occurredAt(), contact.recordedAt(), contact.recordedBy(),
					contact.summary(), contact.statusHistoryEntryId(), contact.followUpTaskId());
		}

		@Override
		public String toString() {
			return "ContactResponse[id=" + this.id + ", <hidden>]";
		}

	}

	/** Contract schema {@code ContactPage}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ContactPageResponse(List<ContactResponse> items, @Nullable String nextCursor) {

		static ContactPageResponse from(ContactPage page) {
			return new ContactPageResponse(page.items().stream().map(ContactResponse::from).toList(),
					ContactLogCursors.encode(page.next()));
		}

	}

	/** Contract schema {@code FollowUpTask}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record FollowUpTaskResponse(UUID id, RecordRefResponse record, @Nullable String nextAction, Instant dueAt,
			String timeZone, UUID ownerId, FollowUpTaskStatus status, boolean overdue, @Nullable UUID sourceContactId,
			Instant createdAt, FollowUpTaskCreatorType createdByType, @Nullable UUID createdBy, @Nullable Instant reassignedAt,
			@Nullable UUID reassignedBy, @Nullable Instant completedAt, @Nullable UUID completedBy,
			@Nullable String completionNote, long lockVersion) {

		static FollowUpTaskResponse from(FollowUpTaskView task) {
			return new FollowUpTaskResponse(task.id(), RecordRefResponse.from(task.record()), task.nextAction(),
					task.dueAt(), task.timeZone().getId(), task.ownerId(), task.status(), task.overdue(),
					task.sourceContactId(), task.createdAt(), task.createdByType(), task.createdBy(),
					task.reassignedAt(), task.reassignedBy(), task.completedAt(), task.completedBy(),
					task.completionNote(), task.lockVersion());
		}

		@Override
		public String toString() {
			return "FollowUpTaskResponse[id=" + this.id + ", <hidden>]";
		}

	}

	/** Contract schema {@code FollowUpTaskPage}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record FollowUpTaskPageResponse(List<FollowUpTaskResponse> items, @Nullable String nextCursor) {

		static FollowUpTaskPageResponse from(FollowUpTaskPage page) {
			return new FollowUpTaskPageResponse(page.items().stream().map(FollowUpTaskResponse::from).toList(),
					ContactLogCursors.encode(page.next()));
		}

	}

	/** Contract schema {@code TimelineItem}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record TimelineItemResponse(UUID id, TimelineItemKind kind, Instant occurredAt, TimelineRecordResponse record,
			ActorType actorType, @Nullable UUID staffUserId, @Nullable String event, @Nullable String fromStatus,
			@Nullable String toStatus, @Nullable String source, @Nullable String reasonCode,
			@Nullable Boolean reasonGiven, @Nullable ContactChannel channel, @Nullable ContactDirection direction,
			@Nullable ContactOutcome outcome) {

		static TimelineItemResponse from(TimelineItemView item) {
			return new TimelineItemResponse(item.id(), item.kind(), item.occurredAt(),
					TimelineRecordResponse.from(item.record()), item.actorType(), item.staffUserId(), item.event(),
					item.fromStatus(), item.toStatus(), item.source(), item.reasonCode(),
					item.reasonGiven() ? Boolean.TRUE : null, item.channel(), item.direction(), item.outcome());
		}

	}

	/** Contract schema {@code TimelinePage}. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record TimelinePageResponse(RecordRefResponse record, List<TimelineItemResponse> items,
			@Nullable Boolean relatedRecordsTruncated, @Nullable String nextCursor) {

		static TimelinePageResponse from(TimelinePage page) {
			return new TimelinePageResponse(RecordRefResponse.from(page.record()),
					page.items().stream().map(TimelineItemResponse::from).toList(), page.relatedRecordsTruncated(),
					ContactLogCursors.encode(page.next()));
		}

	}

}
