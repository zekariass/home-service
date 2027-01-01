package com.homeservice.api.communications;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.communications.persistence.ContactEntity;
import com.homeservice.api.communications.persistence.ContactRepository;
import com.homeservice.api.communications.persistence.FollowUpTaskEntity;
import com.homeservice.api.communications.persistence.FollowUpTaskRepository;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * One read-only timeline per record (communications.yaml THE TIMELINE; Design §8.5): the record's own
 * status changes, its related records' status changes (asked of every module's {@link TimelineSource},
 * at most {@link ContactLogLimits#TIMELINE_MAX_RELATED_RECORDS}), and its contacts and follow-up tasks.
 * Everything is read from the status history and this module's own tables; nothing is copied. Items
 * carry codes only: a status history reason that is not a code is left out ({@code reasonGiven}), and
 * a contact's summary never appears. Works in the caller's market scope.
 */
@Service
public class RecordTimelineService {

	/** The record type of contacts on a timeline. */
	public static final String CONTACT_RECORD_TYPE = "communications.contact";

	/**
	 * A reason shown as a code: at most {@link #REASON_CODE_MAX} characters, in the contract's pattern
	 * (communications.yaml TimelineItem {@code reasonCode}), and without {@link #DIGIT_RUN} once any
	 * UUIDs are left out. That last rule is stricter than the contract, so a phone number never passes.
	 */
	static final Pattern REASON_CODE = Pattern.compile("^[a-z][a-z0-9]*([-:][a-z0-9-]+)*$");

	/** Five or more digits, which may be split by dashes or colons: a phone number, for example. */
	static final Pattern DIGIT_RUN = Pattern.compile("[0-9](?:[-:]?[0-9]){4,}");

	private static final Pattern UUID_TEXT = Pattern
		.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

	static final int REASON_CODE_MAX = 64;

	/** Newest first: by time, then by ID (the canonical text, which orders UUIDs as unsigned values). */
	static final Comparator<TimelineItemView> NEWEST_FIRST = Comparator.comparing(TimelineItemView::occurredAt)
		.thenComparing(item -> item.id().toString())
		.reversed();

	/** The kind of a related record's items, by its record type; any other is OTHER. */
	private static final Map<String, TimelineItemKind> KINDS = Map.ofEntries(
			Map.entry("booking.offer-version", TimelineItemKind.OFFER),
			Map.entry("assignment.assignment", TimelineItemKind.ASSIGNMENT),
			Map.entry("scheduling.occurrence", TimelineItemKind.VISIT),
			Map.entry("scheduling.change-request", TimelineItemKind.CHANGE_REQUEST),
			Map.entry("billing.invoice", TimelineItemKind.INVOICE),
			Map.entry("billing.payment-intent", TimelineItemKind.PAYMENT),
			Map.entry("billing.payment-attempt", TimelineItemKind.PAYMENT),
			Map.entry("billing.payment-link", TimelineItemKind.PAYMENT),
			Map.entry("support.case", TimelineItemKind.CASE),
			Map.entry(FollowUpTaskLifecycle.RECORD_TYPE, TimelineItemKind.FOLLOW_UP_TASK));

	private final TimelineRecords records;

	private final StatusHistory history;

	private final ContactRepository contacts;

	private final FollowUpTaskRepository tasks;

	RecordTimelineService(TimelineRecords records, StatusHistory history, ContactRepository contacts,
			FollowUpTaskRepository tasks) {
		this.records = records;
		this.history = history;
		this.contacts = contacts;
		this.tasks = tasks;
	}

	/**
	 * One page of the record's timeline, newest first, after {@code after}.
	 * @param kinds only items of these kinds; every kind when empty
	 * @param withContacts whether CONTACT and FOLLOW_UP_TASK items are included (the caller holds
	 * {@link ContactLogPermissions#VIEW_CONTACTS})
	 * @throws RecordNotFoundException if the record does not exist in the market or the caller may not see it
	 */
	@Transactional(readOnly = true)
	public TimelinePage timeline(RecordRef record, UUID staffUserId, Set<TimelineItemKind> kinds,
			boolean withContacts, @Nullable PagePosition after, int limit) {
		this.records.requireVisible(record, staffUserId);
		TimelineRecords.Related related = this.records.visibleRelated(record, staffUserId);
		UUID marketId = MarketScope.require();
		List<TimelineItemView> items = new ArrayList<>();
		statusItems(marketId, record, TimelineItemKind.STATUS, items);
		for (RecordRef ref : related.records()) {
			statusItems(marketId, ref, KINDS.getOrDefault(ref.recordType(), TimelineItemKind.OTHER), items);
		}
		if (withContacts) {
			for (ContactEntity contact : this.contacts.findByRecordTypeAndRecordId(record.recordType(),
					record.recordId())) {
				items.add(contactItem(contact));
			}
			for (FollowUpTaskEntity task : this.tasks.findByRecordTypeAndRecordId(record.recordType(),
					record.recordId())) {
				statusItems(marketId, RecordRef.of(FollowUpTaskLifecycle.RECORD_TYPE, task.id()),
						TimelineItemKind.FOLLOW_UP_TASK, items);
			}
		}
		List<TimelineItemView> page = items.stream()
			.filter(item -> kinds.isEmpty() || kinds.contains(item.kind()))
			.filter(item -> after == null || NEWEST_FIRST.compare(item, positionItem(after)) > 0)
			.sorted(NEWEST_FIRST)
			.limit(limit + 1L)
			.toList();
		boolean more = page.size() > limit;
		List<TimelineItemView> shown = more ? page.subList(0, limit) : page;
		TimelineItemView last = shown.isEmpty() ? null : shown.getLast();
		return new TimelinePage(record, List.copyOf(shown), related.truncated(),
				(more && last != null) ? new PagePosition(last.occurredAt(), last.id()) : null);
	}

	/**
	 * Whether a status history entry belongs to the record or to one of the related records the caller
	 * may see (the records of its timeline), for a contact that names the change it led to.
	 */
	@Transactional(readOnly = true)
	public boolean isEntryOfTimeline(RecordRef record, UUID staffUserId, UUID entryId) {
		UUID marketId = MarketScope.require();
		List<RecordRef> refs = new ArrayList<>();
		refs.add(record);
		refs.addAll(this.records.visibleRelated(record, staffUserId).records());
		for (RecordRef ref : refs) {
			for (StatusHistoryEntry entry : this.history.timeline(marketId, ref.recordType(), ref.recordId())) {
				if (entry.id().equals(entryId)) {
					return true;
				}
			}
		}
		return false;
	}

	private void statusItems(UUID marketId, RecordRef ref, TimelineItemKind kind, List<TimelineItemView> items) {
		for (StatusHistoryEntry entry : this.history.timeline(marketId, ref.recordType(), ref.recordId())) {
			items.add(statusItem(entry, kind));
		}
	}

	/** A status history entry as a timeline item: codes only, the reason only when it is a code. */
	static TimelineItemView statusItem(StatusHistoryEntry entry, TimelineItemKind kind) {
		String reason = entry.reason();
		boolean code = reason != null && isReasonCode(reason);
		return new TimelineItemView(entry.id(), kind, entry.occurredAt(),
				RecordRef.of(entry.recordType(), entry.recordId()), entry.actor().type(), staffUserId(entry),
				entry.event(), entry.previousStatus(), entry.newStatus(), entry.source(), code ? reason : null,
				reason != null && !code, null, null, null);
	}

	static boolean isReasonCode(String reason) {
		return reason.length() <= REASON_CODE_MAX && REASON_CODE.matcher(reason).matches()
				&& !DIGIT_RUN.matcher(UUID_TEXT.matcher(reason).replaceAll(":")).find();
	}

	private static @Nullable UUID staffUserId(StatusHistoryEntry entry) {
		if (entry.actor().type() != ActorType.STAFF) {
			return null;
		}
		try {
			return UUID.fromString(entry.actor().id());
		}
		catch (IllegalArgumentException ex) {
			return null;
		}
	}

	/** A contact as a timeline item: its channel, direction and outcome, never its summary. */
	static TimelineItemView contactItem(ContactEntity contact) {
		return new TimelineItemView(contact.id(), TimelineItemKind.CONTACT, contact.getOccurredAt(),
				RecordRef.of(CONTACT_RECORD_TYPE, contact.id()), ActorType.STAFF, contact.getRecordedBy(), null, null,
				null, null, null, false, contact.getChannel(), contact.getDirection(), contact.getOutcome());
	}

	private static TimelineItemView positionItem(PagePosition position) {
		return new TimelineItemView(position.id(), TimelineItemKind.OTHER, position.at(),
				RecordRef.of(CONTACT_RECORD_TYPE, position.id()), ActorType.SYSTEM, null, null, null, null, null, null,
				false, null, null, null);
	}

}
