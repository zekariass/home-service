package com.homeservice.api.communications;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.communications.persistence.FollowUpTaskEntity;
import com.homeservice.api.communications.persistence.FollowUpTaskQueries;
import com.homeservice.api.communications.persistence.FollowUpTaskRepository;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * Follow-up tasks (communications.yaml FOLLOW-UP TASKS; Design §8.3, §8.4): a next action on a
 * record, due at an instant, owned by an eligible staff user ({@link #ownerEligible}), OPEN until
 * completed. Works in the caller's market
 * scope. The record's visibility is checked with its module's {@link TimelineSource} (404 otherwise).
 * The next action and the completion note are free text: they stay on the task, and never go into the
 * status history (whose entries carry no reason), the audit log, events or logs. No deadline timer:
 * a due or overdue task notifies nobody (Q3); Admin lists the overdue ones.
 */
@Service
public class FollowUpTaskService {

	/** The source of staff changes in the status history. */
	static final String STAFF_SOURCE = "admin-console";

	private static final String IDEMPOTENCY_CONSTRAINT = "follow_up_tasks_idempotency";

	private final FollowUpTaskRepository tasks;

	private final FollowUpTaskQueries queries;

	private final TimelineRecords records;

	private final StatusHistory history;

	private final MarketPermissions permissions;

	private final MarketService markets;

	private final Clock clock;

	FollowUpTaskService(FollowUpTaskRepository tasks, FollowUpTaskQueries queries, TimelineRecords records,
			StatusHistory history, MarketPermissions permissions, MarketService markets, Clock clock) {
		this.tasks = tasks;
		this.queries = queries;
		this.records = records;
		this.history = history;
		this.permissions = permissions;
		this.markets = markets;
		this.clock = clock;
	}

	/**
	 * Creates an OPEN task on a record the caller may see. A retry with the same Idempotency-Key and the
	 * same input returns the task it created.
	 * @throws RecordNotFoundException if the record does not exist in the market or the caller may not see it
	 * @throws ContactLogIdempotencyKeyReusedException if the key was used with other input
	 * @throws ContactLogIdempotencyInProgressException if a request with the key is being handled
	 * @throws InvalidContactLogInputException {@code due_in_past}, {@code due_too_far_ahead} or
	 * {@code owner_not_eligible}
	 */
	@Transactional
	public FollowUpTaskView create(RecordRef record, NewFollowUp input, UUID staffUserId, String idempotencyKey) {
		this.records.requireVisible(record, staffUserId);
		UUID owner = ownerOf(input, staffUserId);
		var existing = this.tasks.findByCreatedByAndIdempotencyKey(staffUserId, idempotencyKey);
		if (existing.isPresent()) {
			FollowUpTaskEntity task = existing.get();
			if (!sameTask(task, record, input, owner) || task.getSourceContactId() != null) {
				throw new ContactLogIdempotencyKeyReusedException();
			}
			return view(task, zone());
		}
		Instant now = this.clock.instant();
		List<InvalidContactLogInputException.InputError> errors = validate(record, input, owner, now, "");
		if (!errors.isEmpty()) {
			throw new InvalidContactLogInputException(errors);
		}
		FollowUpTaskEntity task = insert(record, input, owner, staffUserId, null, idempotencyKey, now);
		return view(task, zone());
	}

	/**
	 * The problems of a follow-up to create now, with pointers under {@code prefix} (for example
	 * {@code /followUp}); empty when it can be created.
	 */
	List<InvalidContactLogInputException.InputError> validate(RecordRef record, NewFollowUp input, UUID owner,
			Instant now, String prefix) {
		List<InvalidContactLogInputException.InputError> errors = new ArrayList<>();
		if (!input.dueAt().isAfter(now)) {
			errors.add(new InvalidContactLogInputException.InputError(prefix + "/dueAt", "due_in_past"));
		}
		else if (input.dueAt().isAfter(now.plus(ContactLogLimits.FOLLOW_UP_MAX_AHEAD))) {
			errors.add(new InvalidContactLogInputException.InputError(prefix + "/dueAt", "due_too_far_ahead"));
		}
		if (!ownerEligible(record, owner)) {
			errors.add(new InvalidContactLogInputException.InputError(prefix + "/ownerId", "owner_not_eligible"));
		}
		return errors;
	}

	/**
	 * Whether a staff user may own a task on the record, so that it shows in their own list and they can
	 * work it (communications.yaml FOLLOW-UP TASKS, OWNER): an active staff user holding
	 * {@link ContactLogPermissions#RECORD_CONTACTS} and {@link ContactLogPermissions#VIEW_CONTACTS} in the
	 * market, who may see the record.
	 */
	boolean ownerEligible(RecordRef record, UUID owner) {
		return this.permissions.staffUserHas(owner, ContactLogPermissions.RECORD_CONTACTS)
				&& this.permissions.staffUserHas(owner, ContactLogPermissions.VIEW_CONTACTS)
				&& this.records.canView(record, owner);
	}

	/** The task's owner: the one named, or the caller. */
	static UUID ownerOf(NewFollowUp input, UUID staffUserId) {
		return (input.ownerId() != null) ? input.ownerId() : staffUserId;
	}

	/** Whether a stored task is the one this input would create (an Idempotency-Key retry). */
	static boolean sameTask(FollowUpTaskEntity task, RecordRef record, NewFollowUp input, UUID owner) {
		return task.getRecordType().equals(record.recordType()) && task.getRecordId().equals(record.recordId())
				&& Objects.equals(task.getNextAction(), input.nextAction()) && task.getDueAt().equals(input.dueAt())
				&& task.getCreatedByType() == FollowUpTaskCreatorType.STAFF
				&& (task.getReassignedAt() != null || task.getOwnerId().equals(owner));
	}

	/**
	 * Stores an OPEN task and the first entry of its status history, in the caller's transaction, after
	 * its input was validated.
	 */
	FollowUpTaskEntity insert(RecordRef record, NewFollowUp input, UUID owner, UUID staffUserId,
			@Nullable UUID sourceContactId, @Nullable String idempotencyKey, Instant now) {
		FollowUpTaskEntity task;
		try {
			task = this.tasks.saveAndFlush(new FollowUpTaskEntity(record.recordType(), record.recordId(),
					input.nextAction(), input.dueAt(), owner, staffUserId, sourceContactId, idempotencyKey));
		}
		catch (DataIntegrityViolationException ex) {
			if (idempotencyKey != null && violated(ex, IDEMPOTENCY_CONSTRAINT)) {
				throw new ContactLogIdempotencyInProgressException();
			}
			throw ex;
		}
		this.history.recordTransition(StatusChange.created(FollowUpTaskLifecycle.RECORD_TYPE, task.id(),
				MarketScope.require(), FollowUpTaskStatus.OPEN, FollowUpTaskLifecycle.CREATED_EVENT,
				Actor.staff(staffUserId.toString()), STAFF_SOURCE, null, now));
		return task;
	}

	static boolean violated(DataIntegrityViolationException ex, String constraint) {
		String message = ex.getMostSpecificCause().getMessage();
		return message != null && message.contains(constraint);
	}

	/**
	 * A page of the market's tasks, earliest due first. Tasks of records the caller may not see are left
	 * out; with a record filter, such a record is a 404.
	 * @throws RecordNotFoundException for a record filter the caller may not see
	 */
	@Transactional(readOnly = true)
	public FollowUpTaskPage list(FollowUpTaskFilter filter, UUID staffUserId, @Nullable PagePosition after,
			int limit) {
		if (filter.record() != null) {
			this.records.requireVisible(filter.record(), staffUserId);
		}
		Instant now = this.clock.instant();
		RecordRef record = filter.record();
		List<FollowUpTaskEntity> rows = this.queries.page(filter.ownerId(),
				(record != null) ? record.recordType() : null, (record != null) ? record.recordId() : null,
				filter.statuses(), filter.overdueOnly() ? now : null, (after != null) ? after.at() : null,
				(after != null) ? after.id() : null, limit + 1);
		boolean more = rows.size() > limit;
		List<FollowUpTaskEntity> page = more ? rows.subList(0, limit) : rows;
		ZoneId zone = zone();
		Map<RecordRef, Boolean> visible = new HashMap<>();
		List<FollowUpTaskView> items = new ArrayList<>();
		for (FollowUpTaskEntity task : page) {
			RecordRef ref = RecordRef.of(task.getRecordType(), task.getRecordId());
			if (visible.computeIfAbsent(ref, key -> this.records.canView(key, staffUserId))) {
				items.add(view(task, zone, now));
			}
		}
		FollowUpTaskEntity last = page.isEmpty() ? null : page.getLast();
		return new FollowUpTaskPage(items,
				(more && last != null) ? new PagePosition(last.getDueAt(), last.id()) : null);
	}

	/**
	 * OPEN to COMPLETED, with an optional note kept on the task. Any staff user with the permissions may
	 * complete it.
	 * @throws FollowUpTaskNotFoundException if there is no such task, or it is on a record the caller may not see
	 * @throws FollowUpTaskStateConflictException if it is not OPEN
	 * @throws OptimisticLockingFailureException if {@code lockVersion} is not the task's
	 */
	@Transactional
	public FollowUpTaskView complete(UUID taskId, long lockVersion, @Nullable String note, UUID staffUserId) {
		FollowUpTaskEntity task = visibleTask(taskId, staffUserId);
		TransitionResult<FollowUpTaskStatus, FollowUpTaskLifecycle.Event> result;
		try {
			result = decide(task, FollowUpTaskLifecycle.Event.COMPLETE, Actor.staff(staffUserId.toString()));
		}
		catch (TransitionRejectedException ex) {
			if (ex.reason() == TransitionRejectedException.Reason.NO_SUCH_TRANSITION) {
				throw new FollowUpTaskStateConflictException();
			}
			throw ex;
		}
		requireVersion(task, lockVersion);
		store(task, result, staffUserId, this.clock.instant(), note);
		return view(task, zone());
	}

	/**
	 * Gives an OPEN task to another owner; its status and due time stay.
	 * @throws FollowUpTaskNotFoundException if there is no such task, or it is on a record the caller may not see
	 * @throws FollowUpTaskStateConflictException if it is not OPEN
	 * @throws OptimisticLockingFailureException if {@code lockVersion} is not the task's
	 * @throws InvalidContactLogInputException {@code owner_not_eligible}
	 */
	@Transactional
	public FollowUpTaskView reassign(UUID taskId, long lockVersion, UUID ownerId, UUID staffUserId) {
		FollowUpTaskEntity task = visibleTask(taskId, staffUserId);
		if (task.getStatus() != FollowUpTaskStatus.OPEN) {
			throw new FollowUpTaskStateConflictException();
		}
		requireVersion(task, lockVersion);
		if (!ownerEligible(RecordRef.of(task.getRecordType(), task.getRecordId()), ownerId)) {
			throw new InvalidContactLogInputException("/ownerId", "owner_not_eligible");
		}
		task.reassign(ownerId, staffUserId, this.clock.instant());
		this.tasks.flush();
		return view(task, zone());
	}

	/**
	 * Decides an event with the transition table, before anything is written (the table test's entry
	 * point, with {@link #store}).
	 * @throws TransitionRejectedException when the table refuses it
	 */
	static TransitionResult<FollowUpTaskStatus, FollowUpTaskLifecycle.Event> decide(FollowUpTaskEntity task,
			FollowUpTaskLifecycle.Event event, Actor actor) {
		return FollowUpTaskLifecycle.TABLE.apply(task.getStatus(), event, actor, FollowUpTaskLifecycle.Context.NONE);
	}

	/** Stores the result's status with its history entry (no reason: the note stays on the task). */
	void store(FollowUpTaskEntity task, TransitionResult<FollowUpTaskStatus, FollowUpTaskLifecycle.Event> result,
			UUID staffUserId, Instant now, @Nullable String note) {
		task.complete(result.to(), staffUserId, now, note);
		this.history.recordTransition(FollowUpTaskLifecycle.RECORD_TYPE, task.id(), MarketScope.require(), result,
				STAFF_SOURCE, null, now);
		this.tasks.flush();
	}

	private FollowUpTaskEntity visibleTask(UUID taskId, UUID staffUserId) {
		FollowUpTaskEntity task = this.tasks.findById(taskId).orElseThrow(FollowUpTaskNotFoundException::new);
		if (!this.records.canView(RecordRef.of(task.getRecordType(), task.getRecordId()), staffUserId)) {
			throw new FollowUpTaskNotFoundException();
		}
		return task;
	}

	private static void requireVersion(FollowUpTaskEntity task, long lockVersion) {
		if (task.getVersion() != lockVersion) {
			throw new OptimisticLockingFailureException("Follow-up task " + task.id() + " changed");
		}
	}

	/** The market's time zone, in which Admin shows due times. */
	ZoneId zone() {
		return this.markets.currentMarket().timeZone();
	}

	FollowUpTaskView view(FollowUpTaskEntity task, ZoneId zone) {
		return view(task, zone, this.clock.instant());
	}

	static FollowUpTaskView view(FollowUpTaskEntity task, ZoneId zone, Instant now) {
		boolean overdue = task.getStatus() == FollowUpTaskStatus.OPEN && task.getDueAt().isBefore(now);
		return new FollowUpTaskView(task.id(), RecordRef.of(task.getRecordType(), task.getRecordId()),
				task.getNextAction(), task.getDueAt(), zone, task.getOwnerId(), task.getStatus(), overdue,
				task.getSourceContactId(), Objects.requireNonNull(task.getCreatedAt(), "createdAt"),
				task.getCreatedByType(), task.getCreatedBy(), task.getReassignedAt(), task.getReassignedBy(),
				task.getCompletedAt(), task.getCompletedBy(), task.getCompletionNote(), task.getVersion());
	}

}
