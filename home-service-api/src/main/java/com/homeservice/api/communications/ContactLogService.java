package com.homeservice.api.communications;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.communications.persistence.ContactEntity;
import com.homeservice.api.communications.persistence.ContactRepository;
import com.homeservice.api.communications.persistence.FollowUpTaskEntity;
import com.homeservice.api.communications.persistence.FollowUpTaskRepository;

/**
 * The contact log (communications.yaml CONTACT LOG; Design §8.4): calls, messages, visits and
 * internal notes that staff record on a record after they happened, optionally with a follow-up task
 * created in the same transaction ("follow-up tomorrow", Plan P1.G1). A logged contact never changes a
 * status, and is never edited. Its summary is free text kept only here, where it can be erased: never
 * logged, never in an event, the status history or the audit log. Works in the caller's market scope.
 * The record's visibility is checked with its module's {@link TimelineSource} (404 otherwise).
 */
@Service
public class ContactLogService {

	private static final String IDEMPOTENCY_CONSTRAINT = "communication_contacts_idempotency";

	private final ContactRepository contacts;

	private final FollowUpTaskRepository tasks;

	private final FollowUpTaskService followUps;

	private final RecordTimelineService timelines;

	private final TimelineRecords records;

	private final Clock clock;

	ContactLogService(ContactRepository contacts, FollowUpTaskRepository tasks, FollowUpTaskService followUps,
			RecordTimelineService timelines, TimelineRecords records, Clock clock) {
		this.contacts = contacts;
		this.tasks = tasks;
		this.followUps = followUps;
		this.timelines = timelines;
		this.records = records;
		this.clock = clock;
	}

	/**
	 * Logs a contact, and creates its follow-up task when one is given. A retry with the same
	 * Idempotency-Key and the same input returns the contact it logged.
	 * @throws RecordNotFoundException if the record does not exist in the market or the caller may not see it
	 * @throws ContactLogIdempotencyKeyReusedException if the key was used with other input
	 * @throws ContactLogIdempotencyInProgressException if a request with the key is being handled
	 * @throws InvalidContactLogInputException with every problem found (communications.yaml
	 * {@code logAdminContact})
	 */
	@Transactional
	public ContactView log(NewContact input, UUID staffUserId, String idempotencyKey) {
		this.records.requireVisible(input.record(), staffUserId);
		Optional<ContactEntity> existing = this.contacts.findByRecordedByAndIdempotencyKey(staffUserId,
				idempotencyKey);
		if (existing.isPresent()) {
			ContactEntity contact = existing.get();
			Optional<FollowUpTaskEntity> task = taskOf(contact.id());
			if (!sameContact(contact, input) || !sameFollowUp(task, input, staffUserId)) {
				throw new ContactLogIdempotencyKeyReusedException();
			}
			return view(contact, task.map(FollowUpTaskEntity::id).orElse(null));
		}
		Instant now = this.clock.instant();
		List<InvalidContactLogInputException.InputError> errors = validate(input, staffUserId, now);
		if (!errors.isEmpty()) {
			throw new InvalidContactLogInputException(errors);
		}
		ContactEntity contact;
		try {
			contact = this.contacts.saveAndFlush(new ContactEntity(input.record().recordType(),
					input.record().recordId(), input.channel(), input.direction(), input.participantType(),
					input.participantId(), input.outcome(), input.occurredAt(), now, staffUserId, input.summary(),
					input.statusHistoryEntryId(), idempotencyKey));
		}
		catch (DataIntegrityViolationException ex) {
			if (FollowUpTaskService.violated(ex, IDEMPOTENCY_CONSTRAINT)) {
				throw new ContactLogIdempotencyInProgressException();
			}
			throw ex;
		}
		UUID taskId = null;
		NewFollowUp followUp = input.followUp();
		if (followUp != null) {
			taskId = this.followUps
				.insert(input.record(), followUp, FollowUpTaskService.ownerOf(followUp, staffUserId), staffUserId,
						contact.id(), null, now)
				.id();
		}
		return view(contact, taskId);
	}

	/**
	 * A page of the record's contacts with their summaries, newest first.
	 * @throws RecordNotFoundException if the record does not exist in the market or the caller may not see it
	 */
	@Transactional(readOnly = true)
	public ContactPage list(RecordRef record, UUID staffUserId, @Nullable PagePosition after, int limit) {
		this.records.requireVisible(record, staffUserId);
		List<ContactEntity> rows = (after == null)
				? this.contacts.firstPage(record.recordType(), record.recordId(), Limit.of(limit + 1))
				: this.contacts.pageAfter(record.recordType(), record.recordId(), after.at(), after.id(),
						Limit.of(limit + 1));
		boolean more = rows.size() > limit;
		List<ContactEntity> page = more ? rows.subList(0, limit) : rows;
		Map<UUID, UUID> taskIds = page.isEmpty() ? Map.of()
				: this.tasks.findBySourceContactIdIn(page.stream().map(ContactEntity::id).toList())
					.stream()
					.collect(Collectors.toMap(task -> Objects.requireNonNull(task.getSourceContactId()),
							FollowUpTaskEntity::id, (first, second) -> first));
		List<ContactView> items = page.stream().map(contact -> view(contact, taskIds.get(contact.id()))).toList();
		ContactEntity last = page.isEmpty() ? null : page.getLast();
		return new ContactPage(items, (more && last != null) ? new PagePosition(last.getOccurredAt(), last.id()) : null);
	}

	/** Every problem of the input, with its pointer and code; empty when it can be logged. */
	private List<InvalidContactLogInputException.InputError> validate(NewContact input, UUID staffUserId, Instant now) {
		List<InvalidContactLogInputException.InputError> errors = new ArrayList<>();
		if (input.occurredAt().isAfter(now)) {
			errors.add(error("/occurredAt", "in_future"));
		}
		if (input.channel() == ContactChannel.NOTE) {
			if (input.participantType() != null) {
				errors.add(error("/participant", "not_allowed_for_note"));
			}
			if (input.direction() != null) {
				errors.add(error("/direction", "not_allowed_for_note"));
			}
			if (input.outcome() != null) {
				errors.add(error("/outcome", "not_allowed_for_note"));
			}
			if (input.summary() == null) {
				errors.add(error("/summary", "summary_required"));
			}
		}
		else {
			if (input.participantType() == null) {
				errors.add(error("/participant", "participant_required"));
			}
			else if (input.participantType() == ContactParticipantType.OTHER) {
				if (input.participantId() != null) {
					errors.add(error("/participant/id", "not_allowed_for_other"));
				}
			}
			else if (input.participantId() == null) {
				errors.add(error("/participant/id", "participant_required"));
			}
			if (input.direction() == null) {
				errors.add(error("/direction", "direction_required"));
			}
			if (input.outcome() == null) {
				errors.add(error("/outcome", "outcome_required"));
			}
		}
		UUID entryId = input.statusHistoryEntryId();
		if (entryId != null && !this.timelines.isEntryOfTimeline(input.record(), staffUserId, entryId)) {
			errors.add(error("/statusHistoryEntryId", "status_change_not_of_record"));
		}
		NewFollowUp followUp = input.followUp();
		if (followUp != null) {
			errors.addAll(this.followUps.validate(input.record(), followUp,
					FollowUpTaskService.ownerOf(followUp, staffUserId), now, "/followUp"));
		}
		return errors;
	}

	private static InvalidContactLogInputException.InputError error(String pointer, String code) {
		return new InvalidContactLogInputException.InputError(pointer, code);
	}

	private Optional<FollowUpTaskEntity> taskOf(UUID contactId) {
		return this.tasks.findBySourceContactIdIn(List.of(contactId)).stream().findFirst();
	}

	/** Whether a stored contact is the one this input would log (an Idempotency-Key retry). */
	private static boolean sameContact(ContactEntity contact, NewContact input) {
		return contact.getRecordType().equals(input.record().recordType())
				&& contact.getRecordId().equals(input.record().recordId()) && contact.getChannel() == input.channel()
				&& contact.getDirection() == input.direction() && contact.getParticipantType() == input.participantType()
				&& Objects.equals(contact.getParticipantId(), input.participantId())
				&& contact.getOutcome() == input.outcome() && contact.getOccurredAt().equals(input.occurredAt())
				&& Objects.equals(contact.getSummary(), input.summary())
				&& Objects.equals(contact.getStatusHistoryEntryId(), input.statusHistoryEntryId());
	}

	private static boolean sameFollowUp(Optional<FollowUpTaskEntity> task, NewContact input, UUID staffUserId) {
		NewFollowUp followUp = input.followUp();
		if (followUp == null || task.isEmpty()) {
			return followUp == null && task.isEmpty();
		}
		return FollowUpTaskService.sameTask(task.get(), input.record(), followUp,
				FollowUpTaskService.ownerOf(followUp, staffUserId));
	}

	static ContactView view(ContactEntity contact, @Nullable UUID followUpTaskId) {
		return new ContactView(contact.id(), RecordRef.of(contact.getRecordType(), contact.getRecordId()),
				contact.getChannel(), contact.getDirection(), contact.getParticipantType(), contact.getParticipantId(),
				contact.getOutcome(), contact.getOccurredAt(), contact.getRecordedAt(), contact.getRecordedBy(),
				contact.getSummary(), contact.getStatusHistoryEntryId(), followUpTaskId);
	}

}
