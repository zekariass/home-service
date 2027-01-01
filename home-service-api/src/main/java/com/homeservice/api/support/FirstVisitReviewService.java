package com.homeservice.api.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceSummaryView;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.shared.access.FirstVisitReviewOverdue;
import com.homeservice.api.shared.access.SensitiveDetailsAccess;
import com.homeservice.api.shared.access.SensitiveDetailsAccessLog;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.support.FirstVisitReviewLifecycle.Context;
import com.homeservice.api.support.FirstVisitReviewLifecycle.Event;
import com.homeservice.api.support.MeetAndGreetView.StaffAction;
import com.homeservice.api.support.SafeguardingRequirementsView.Item;
import com.homeservice.api.support.SafeguardingRequirementsView.RequirementSet;
import com.homeservice.api.support.persistence.FirstVisitReviewEntity;
import com.homeservice.api.support.persistence.FirstVisitReviewRepository;
import com.homeservice.api.support.persistence.SafeguardingStaffNoteEntity;
import com.homeservice.api.support.persistence.SafeguardingStaffNoteRepository;

/**
 * First-visit reviews (support.yaml FIRST-VISIT REVIEWS; Design §12.4: "supervisor review, or a
 * check-in call, during the first visits"). Q7, owner 2026-12-31, accepted the register's
 * recommendation: "accept 3 and 24 hours, but block the next visit when a review is more than 48
 * hours overdue". Every number is per-market configuration, seeded ILLUSTRATIVE:
 * <ul>
 * <li>when an assignment of a provider to a visit of a service whose requirements include
 * FIRST_VISIT_REVIEW becomes ACCEPTED, a PENDING review is created if fewer than
 * {@code reviewedVisitCount} (3) reviews of that provider, household (the recipient customer, Q5) and
 * category for visits starting at or before this one exist that are not CANCELLED ({@link #accepted},
 * under a lock per provider, household and category);</li>
 * <li>it is due {@code reviewDueHoursAfterVisit} (24) after the visit's end ({@code dueBy}); from
 * {@code blocksFrom}, {@code reviewOverdueBlockHours} (48) later, a review still PENDING makes the
 * provider not cleared for the household in the category ({@link SafeguardingClearances}), which
 * blocks their next visit there through the assignment gate;</li>
 * <li>two timers, at {@code dueBy} and at {@code blocksFrom}, cancel a review whose visit did not
 * happen (the occurrence MISSED, NO_ACCESS, SKIPPED, RESCHEDULED or CANCELLED), so such a review
 * never blocks ({@link #check});</li>
 * <li>when the block time comes and the review is still PENDING, the provider's not-yet-begun visits
 * with the household in the category are released by assignment ({@link #check});</li>
 * <li>a CONCERNS finding holds the provider back from new enhanced-tier work until the officer
 * approves it (Q8, owner 2026-12-31; {@link FirstVisitReviewLifecycle}).</li>
 * </ul>
 * A supervisor records the finding; the safeguarding officer ({@link SafeguardingPermissions#APPROVE},
 * checked by the web layer) approves, returns or escalates it, never the one who recorded it and
 * never the one who performed it (403). Free text goes only into safeguarding staff notes. Works in
 * the caller's market scope.
 * <p>
 * OPEN-QUESTION (P1.S0-C, Q7; https://github.com/zekariass/home-service/pull/95): the due timer
 * does not notify the officer: the communications module has no staff recipient yet. The review is
 * listed as overdue in the safeguarding queue instead.
 */
@Service
public class FirstVisitReviewService {

	/** The AuditLog action of the officer's decision. */
	public static final String DECIDED_ACTION = "support.first-visit-review.decided";

	/** The timer action that re-checks a review at its due time and its block time. */
	static final String CHECK_ACTION = "support.first-visit-review.check";

	static final String GET_OPERATION = "getAdminFirstVisitReview";

	static final String SOURCE = "admin-console";

	static final String SYSTEM_SOURCE = "event";

	/** Occurrence statuses in which the visit did not happen: the review is cancelled. */
	static final Set<OccurrenceStatus> NOT_HAPPENED = Set.of(OccurrenceStatus.MISSED, OccurrenceStatus.NO_ACCESS,
			OccurrenceStatus.SKIPPED, OccurrenceStatus.RESCHEDULED, OccurrenceStatus.CANCELLED);

	private static final Actor SYSTEM = Actor.system("support");

	private final FirstVisitReviewRepository reviews;

	private final SafeguardingStaffNoteRepository notes;

	private final SafeguardingRequirements requirements;

	private final CatalogueService catalogue;

	private final AgreementService agreements;

	private final StatusHistory history;

	private final AuditLog audit;

	private final SensitiveDetailsAccessLog accessLog;

	private final Timers timers;

	private final ApplicationEventPublisher events;

	private final EntityManager entityManager;

	private final JdbcClient jdbc;

	private final Clock clock;

	FirstVisitReviewService(FirstVisitReviewRepository reviews, SafeguardingStaffNoteRepository notes,
			SafeguardingRequirements requirements, CatalogueService catalogue, AgreementService agreements,
			StatusHistory history, AuditLog audit, SensitiveDetailsAccessLog accessLog, Timers timers,
			ApplicationEventPublisher events, EntityManager entityManager, JdbcClient jdbc, Clock clock) {
		this.reviews = reviews;
		this.notes = notes;
		this.requirements = requirements;
		this.catalogue = catalogue;
		this.agreements = agreements;
		this.history = history;
		this.audit = audit;
		this.accessLog = accessLog;
		this.timers = timers;
		this.events = events;
		this.entityManager = entityManager;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	// Reads

	/**
	 * A review, with its staff notes when {@code withNotes}: the caller holds
	 * {@link SafeguardingPermissions#VIEW_NOTES}, and the read is written to the access log first
	 * (503 {@code access-log-unavailable}, with nothing shown, when it cannot be).
	 * @throws SafeguardingNotFoundException if the market has no such review
	 */
	@Transactional
	public FirstVisitReviewView get(Actor staff, UUID reviewId, boolean withNotes) {
		MarketScope.require();
		FirstVisitReviewEntity found = load(reviewId);
		if (withNotes) {
			this.accessLog.record(SensitiveDetailsAccess.byStaff(staffId(staff),
					SafeguardingPermissions.VIEW_NOTES.code(), found.getCustomerId(), FirstVisitReviewLifecycle.RECORD_TYPE,
					found.id(), List.of(MeetAndGreetService.NOTES_SECTION), MeetAndGreetService.NOTES_PURPOSE,
					GET_OPERATION));
		}
		return view(found, withNotes);
	}

	/**
	 * Reviews, soonest {@code dueBy} first; summaries without history or notes. With
	 * {@code overdueOnly}, only PENDING ones past {@code dueBy}.
	 */
	@Transactional(readOnly = true)
	public FirstVisitReviewView.Page list(@Nullable UUID providerId, @Nullable UUID customerId,
			Collection<FirstVisitReviewStatus> statuses, boolean overdueOnly, @Nullable String cursor, int limit) {
		MarketScope.require();
		int offset = SafeguardingCursor.decode(cursor);
		List<String> codes = statuses.isEmpty() ? List.of(FirstVisitReviewStatus.PENDING.name())
				: statuses.stream().map(Enum::name).toList();
		Instant now = this.clock.instant();
		List<FirstVisitReviewEntity> found = this.reviews.findPage(providerId, customerId, statuses.isEmpty(), codes,
				overdueOnly, now, PageRequest.of(0, offset + limit + 1));
		List<FirstVisitReviewView> page = found.stream()
			.skip(offset)
			.limit(limit)
			.map(review -> build(review, List.of(), List.of(), false, now))
			.toList();
		return new FirstVisitReviewView.Page(page,
				(found.size() > offset + limit) ? SafeguardingCursor.encode(offset + limit) : null);
	}

	// Changes

	/**
	 * Records the supervisor's finding of a PENDING review, to AWAITING_APPROVAL. A CONCERNS finding
	 * holds the provider back from new enhanced-tier work until the officer decides (Q8).
	 * @throws InvalidSafeguardingInputException 422 {@code before_visit} or {@code in_future}
	 * @throws SafeguardingStateConflictException 409, the review is not PENDING
	 */
	@Transactional
	public FirstVisitReviewView recordFinding(Actor staff, UUID reviewId, long lockVersion,
			FirstVisitReviewView.FindingInput input) {
		MarketScope.require();
		FirstVisitReviewEntity found = loadAt(reviewId, lockVersion);
		Instant now = this.clock.instant();
		MeetAndGreetService.checkNote(input.note(), "/note");
		Event event = (input.result() == FirstVisitReviewResult.CONCERNS) ? Event.RECORD_CONCERNS
				: Event.RECORD_NO_CONCERNS;
		TransitionResult<FirstVisitReviewStatus, Event> result = apply(found, event, staff, new Context(true));
		if (input.performedAt().isBefore(found.getVisitStartsAt())) {
			throw new InvalidSafeguardingInputException("The review cannot have been made before the visit started.",
					"/performedAt", "before_visit");
		}
		if (input.performedAt().isAfter(now)) {
			throw new InvalidSafeguardingInputException("The review cannot have been made in the future.",
					"/performedAt", "in_future");
		}
		UUID staffId = staffId(staff);
		found.recordFinding(input.method().name(), input.result().name(), input.performedAt(), input.performedBy(),
				staffId, now);
		record(found, result, null, SOURCE, now);
		note(found.id(), SafeguardingStaffNoteKind.FINDING, input.note(), staffId, now);
		return view(this.reviews.saveAndFlush(found), false);
	}

	/**
	 * The safeguarding officer's decision on a review AWAITING_APPROVAL: APPROVE, RETURN (back to
	 * PENDING) or ESCALATE; and APPROVE of an ESCALATED one. The caller holds
	 * {@link SafeguardingPermissions#APPROVE} (checked by the web layer); here: never the staff member
	 * who recorded the latest finding and never the one who performed it (403). Only APPROVE ends the
	 * hold of a CONCERNS finding (Q8; {@link FirstVisitReviewLifecycle}).
	 * <p>
	 * A returned review keeps its {@code dueBy} and {@code blocksFrom} (fail closed): returned after
	 * {@code blocksFrom}, it blocks at once, and the provider's not-yet-begun visits with the household
	 * in the category are released as when the block time comes ({@link FirstVisitReviewOverdue}).
	 */
	@Transactional
	public FirstVisitReviewView decide(Actor staff, UUID reviewId, long lockVersion, FirstVisitReviewDecision decision,
			@Nullable String note) {
		UUID marketId = MarketScope.require();
		FirstVisitReviewEntity found = loadAt(reviewId, lockVersion);
		Instant now = this.clock.instant();
		MeetAndGreetService.checkNote(note, "/note");
		UUID staffId = staffId(staff);
		boolean apart = MeetAndGreetService.apart(found.getRecordedBy(), found.getPerformedBy(), staffId);
		boolean decidable = FirstVisitReviewStatus.AWAITING_APPROVAL.name().equals(found.getStatus())
				|| FirstVisitReviewStatus.ESCALATED.name().equals(found.getStatus());
		if (decidable && !apart) {
			throw new AccessNotPermittedException();
		}
		Event event = switch (decision) {
			case APPROVE -> Event.APPROVE;
			case RETURN -> Event.RETURN;
			case ESCALATE -> Event.ESCALATE;
		};
		TransitionResult<FirstVisitReviewStatus, Event> result = apply(found, event, staff, new Context(apart));
		found.decide(decision.name(), staffId, now);
		record(found, result, null, SOURCE, now);
		if (result.to() == FirstVisitReviewStatus.PENDING && !now.isBefore(found.getBlocksFrom())) {
			overdue(found);
		}
		boolean noteGiven = note(found.id(), SafeguardingStaffNoteKind.DECISION, note, staffId, now);
		this.reviews.saveAndFlush(found);
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("decision", decision.name());
		details.put("noteGiven", noteGiven);
		this.audit.append(new AuditRecord(staff, DECIDED_ACTION, FirstVisitReviewLifecycle.RECORD_TYPE,
				found.id().toString(), marketId, details));
		return view(found, false);
	}

	// The system's steps, in the caller's transaction (a listener's or a timer handler's)

	/**
	 * An assignment became ACCEPTED: creates its PENDING review when the service's requirements include
	 * FIRST_VISIT_REVIEW and the provider has fewer than {@code reviewedVisitCount} reviews with the
	 * household in the category that are not CANCELLED. The count and the insert run under a
	 * transaction-level lock per market, provider, household and category. Lock order: that lock,
	 * then the review row, its StatusHistory and its two timers.
	 */
	void accepted(UUID assignmentId, UUID occurrenceId, UUID providerId) {
		UUID marketId = MarketScope.require();
		if (this.reviews.findByAssignmentId(assignmentId).isPresent()) {
			return;
		}
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		Optional<AgreedServiceView> agreed = this.agreements.agreedService(occurrence.agreementId());
		if (agreed.isEmpty()) {
			return;
		}
		Optional<ServiceSummaryView> service = this.catalogue.findActiveServices(null, null)
			.stream()
			.filter(found -> found.code().equals(agreed.get().serviceCode()))
			.findFirst();
		if (service.isEmpty()) {
			// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/122): a service no longer active
			// gets no review; its later visits are not assigned (the gate clears nobody for it).
			return;
		}
		Optional<Item> item = reviewItem(service.get(), agreed.get().riskTierCode());
		if (item.isEmpty()) {
			return;
		}
		AgreementView agreement = this.agreements.get(occurrence.agreementId());
		UUID customerId = agreement.recipientCustomerId();
		String categoryCode = service.get().categoryCode();
		lockHousehold(marketId, providerId, customerId, categoryCode);
		// Q7(c), counted by visit order: a visit earlier than reviewed ones, accepted later, is reviewed too
		// (a fourth or fifth review is harmless).
		long earlier = this.reviews.countReviewedUpTo(providerId, customerId, categoryCode, occurrence.startsAt());
		int count = Objects.requireNonNull(item.get().reviewedVisitCount());
		if (earlier >= count) {
			return;
		}
		int visitNumber = (int) earlier + 1;
		Instant now = this.clock.instant();
		Instant dueBy = occurrence.endsAt()
			.plus(Duration.ofHours(Objects.requireNonNull(item.get().reviewDueHoursAfterVisit())));
		Integer blockHours = item.get().reviewOverdueBlockHours();
		Instant blocksFrom = dueBy.plus(Duration.ofHours((blockHours == null) ? 0 : blockHours));
		FirstVisitReviewEntity created = this.reviews.saveAndFlush(new FirstVisitReviewEntity(assignmentId,
				occurrenceId, providerId, customerId, agreed.get().serviceCode(), categoryCode, visitNumber,
				occurrence.startsAt(), occurrence.endsAt(), dueBy, blocksFrom, FirstVisitReviewStatus.PENDING.name()));
		this.history.recordTransition(StatusChange.created(FirstVisitReviewLifecycle.RECORD_TYPE, created.id(),
				marketId, FirstVisitReviewStatus.PENDING, FirstVisitReviewLifecycle.CREATED_EVENT, SYSTEM,
				SYSTEM_SOURCE, null, now));
		TimerTarget target = TimerTarget.of(FirstVisitReviewLifecycle.RECORD_TYPE, created.id());
		this.timers.schedule(new TimerRequest(target, CHECK_ACTION, created.getDueBy(), Map.of(),
				"support.first-visit-review-due:" + created.id()));
		this.timers.schedule(new TimerRequest(target, CHECK_ACTION, created.getBlocksFrom(), Map.of(),
				"support.first-visit-review-overdue:" + created.id()));
		this.events.publishEvent(new FirstVisitReviewStatusChanged(UuidV7.next(), marketId, created.id(),
				occurrenceId, providerId, null, FirstVisitReviewStatus.PENDING.name()));
	}

	/**
	 * An assignment was cancelled or released: its PENDING review without a finding is CANCELLED
	 * [system], with OCCURRENCE_ENDED when the occurrence has ended, otherwise ASSIGNMENT_ENDED. A
	 * returned review keeps its finding and stays (a CONCERNS one keeps holding the provider, Q8).
	 * Locks the review row.
	 */
	void assignmentEnded(UUID assignmentId) {
		Optional<FirstVisitReviewEntity> found = this.reviews.findByAssignmentId(assignmentId);
		if (found.isEmpty() || !FirstVisitReviewStatus.PENDING.name().equals(found.get().getStatus())) {
			return;
		}
		FirstVisitReviewEntity locked = lock(found.get().id(), false);
		if (!FirstVisitReviewStatus.PENDING.name().equals(locked.getStatus()) || locked.getResult() != null) {
			return;
		}
		boolean ended = !this.agreements.occurrence(locked.getOccurrenceId()).status().isOpen();
		cancel(locked, ended ? FirstVisitReviewCancellationReason.OCCURRENCE_ENDED
				: FirstVisitReviewCancellationReason.ASSIGNMENT_ENDED);
	}

	/**
	 * The review's due time or block time came (timer {@value #CHECK_ACTION}): a PENDING review without
	 * a finding whose visit did not happen is CANCELLED [system, OCCURRENCE_ENDED], so it never blocks.
	 * Otherwise, from {@code blocksFrom}, a review still PENDING publishes {@link FirstVisitReviewOverdue}
	 * (decided 2027-01-01, orchestrator, following the owner's lapse decision: the overdue block releases
	 * the provider's not-yet-begun visits with the household in the category; assignment does it).
	 * Before then nothing is written: the queue lists it as overdue. Takes the review's row lock
	 * without waiting (NOWAIT), so a staff change holding it makes the handler fail and retry.
	 */
	void check(UUID reviewId) {
		if (this.reviews.findById(reviewId).isEmpty()) {
			return;
		}
		FirstVisitReviewEntity locked = lock(reviewId, true);
		if (!FirstVisitReviewStatus.PENDING.name().equals(locked.getStatus())) {
			return;
		}
		if (locked.getResult() == null
				&& NOT_HAPPENED.contains(this.agreements.occurrence(locked.getOccurrenceId()).status())) {
			cancel(locked, FirstVisitReviewCancellationReason.OCCURRENCE_ENDED);
			return;
		}
		if (!this.clock.instant().isBefore(locked.getBlocksFrom())) {
			overdue(locked);
		}
	}

	/** Tells assignment that the review is past its block time and still PENDING (IDs and codes only). */
	private void overdue(FirstVisitReviewEntity review) {
		this.events.publishEvent(new FirstVisitReviewOverdue(UuidV7.next(), MarketScope.require(), review.id(),
				review.getProviderId(), review.getCustomerId(), review.getCategoryCode()));
	}

	private void cancel(FirstVisitReviewEntity locked, FirstVisitReviewCancellationReason reason) {
		Instant now = this.clock.instant();
		TransitionResult<FirstVisitReviewStatus, Event> result = apply(locked, Event.CANCEL, SYSTEM, new Context(true));
		locked.cancel(reason.name(), now);
		record(locked, result, reason.name(), SYSTEM_SOURCE, now);
		this.reviews.saveAndFlush(locked);
	}

	// The transition table

	/** Applies the event; a rejection is a 409 (the rejection is its cause). Writes nothing. */
	static TransitionResult<FirstVisitReviewStatus, Event> apply(FirstVisitReviewEntity found, Event event, Actor actor,
			Context context) {
		try {
			return FirstVisitReviewLifecycle.TABLE.apply(FirstVisitReviewStatus.valueOf(found.getStatus()), event, actor,
					context);
		}
		catch (TransitionRejectedException rejection) {
			throw new SafeguardingStateConflictException(rejection);
		}
	}

	/** Stores the new status, its StatusHistory row and the event (delivered after commit). */
	void record(FirstVisitReviewEntity found, TransitionResult<FirstVisitReviewStatus, Event> result,
			@Nullable String reasonCode, String source, Instant now) {
		UUID marketId = MarketScope.require();
		found.moveTo(result.to().name());
		this.history.recordTransition(FirstVisitReviewLifecycle.RECORD_TYPE, found.id(), marketId, result, source,
				reasonCode, now);
		this.events.publishEvent(new FirstVisitReviewStatusChanged(UuidV7.next(), marketId, found.id(),
				found.getOccurrenceId(), found.getProviderId(), result.from().name(), result.to().name()));
	}

	// Helpers

	/**
	 * The FIRST_VISIT_REVIEW item of the service's set, or of the recorded tier's set when it differs
	 * (the stricter: most visits, soonest due, soonest block).
	 */
	private Optional<Item> reviewItem(ServiceSummaryView service, String recordedRiskTierCode) {
		Optional<SafeguardingRequirementsView> config = this.requirements.current();
		if (config.isEmpty()) {
			return Optional.empty();
		}
		List<Optional<RequirementSet>> sets = new ArrayList<>();
		sets.add(config.get().forService(service.code(), service.riskTierCode()));
		sets.add(config.get().forService(service.code(), recordedRiskTierCode));
		Item strictest = null;
		for (Optional<RequirementSet> set : sets) {
			for (Item item : set.map(found -> found.ofKind(SafeguardingRequirementKind.FIRST_VISIT_REVIEW))
				.orElse(List.of())) {
				strictest = (strictest == null) ? item : stricter(strictest, item);
			}
		}
		return Optional.ofNullable(strictest);
	}

	private static Item stricter(Item first, Item second) {
		return new Item(first.code(), first.kind(), null, null, null,
				Math.max(Objects.requireNonNull(first.reviewedVisitCount()),
						Objects.requireNonNull(second.reviewedVisitCount())),
				Math.min(Objects.requireNonNull(first.reviewDueHoursAfterVisit()),
						Objects.requireNonNull(second.reviewDueHoursAfterVisit())),
				Math.min(hours(first.reviewOverdueBlockHours()), hours(second.reviewOverdueBlockHours())),
				first.illustrative() || second.illustrative());
	}

	private static int hours(@Nullable Integer hours) {
		return (hours == null) ? 0 : hours;
	}

	/**
	 * A transaction-level advisory lock on the market, provider, household and category, so two
	 * acceptances handled at once never create more than {@code reviewedVisitCount} reviews.
	 */
	private void lockHousehold(UUID marketId, UUID providerId, UUID customerId, String categoryCode) {
		this.jdbc.sql("select count(*) from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) locked")
			.param("key", "support.first-visit-reviews:" + marketId + ":" + providerId + ":" + customerId + ":"
					+ categoryCode)
			.query(Long.class)
			.single();
	}

	/**
	 * The review, read and then locked afresh (Hibernate 7: a lock query on an entity already in the
	 * persistence context would throw on a changed version); without waiting when {@code noWait}.
	 */
	private FirstVisitReviewEntity lock(UUID reviewId, boolean noWait) {
		FirstVisitReviewEntity found = this.entityManager.find(FirstVisitReviewEntity.class, reviewId);
		if (found == null) {
			throw new SafeguardingNotFoundException();
		}
		if (noWait) {
			this.entityManager.refresh(found, LockModeType.PESSIMISTIC_WRITE,
					Map.of("jakarta.persistence.lock.timeout", 0));
		}
		else {
			this.entityManager.refresh(found, LockModeType.PESSIMISTIC_WRITE);
		}
		return found;
	}

	private boolean note(UUID recordId, SafeguardingStaffNoteKind kind, @Nullable String text, UUID staffId,
			Instant now) {
		if (text == null) {
			return false;
		}
		this.notes.save(new SafeguardingStaffNoteEntity(FirstVisitReviewLifecycle.RECORD_TYPE, recordId, kind.name(),
				text, staffId, now));
		return true;
	}

	private FirstVisitReviewEntity load(UUID reviewId) {
		return this.reviews.findById(reviewId).orElseThrow(SafeguardingNotFoundException::new);
	}

	private FirstVisitReviewEntity loadAt(UUID reviewId, long lockVersion) {
		FirstVisitReviewEntity found = load(reviewId);
		if (found.getVersion() != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(FirstVisitReviewEntity.class, reviewId);
		}
		return found;
	}

	private static UUID staffId(Actor staff) {
		if (staff.type() != ActorType.STAFF) {
			throw new AccessNotPermittedException();
		}
		return UUID.fromString(staff.id());
	}

	// Views

	private FirstVisitReviewView view(FirstVisitReviewEntity found, boolean withNotes) {
		List<SafeguardingStaffNoteEntity> recordNotes = this.notes.findByRecordTypeAndRecordIdOrderByWrittenAtAscIdAsc(
				FirstVisitReviewLifecycle.RECORD_TYPE, found.id());
		List<StatusHistoryEntry> timeline = this.history.timeline(MarketScope.require(),
				FirstVisitReviewLifecycle.RECORD_TYPE, found.id());
		return build(found, recordNotes, timeline, withNotes, this.clock.instant());
	}

	private static FirstVisitReviewView build(FirstVisitReviewEntity found, List<SafeguardingStaffNoteEntity> recordNotes,
			List<StatusHistoryEntry> timeline, boolean withNotes, Instant now) {
		FirstVisitReviewView.Finding finding = (found.getResult() == null) ? null
				: new FirstVisitReviewView.Finding(
						FirstVisitReviewMethod.valueOf(Objects.requireNonNull(found.getMethod())),
						FirstVisitReviewResult.valueOf(found.getResult()), Objects.requireNonNull(found.getPerformedAt()),
						Objects.requireNonNull(found.getPerformedBy()),
						new StaffAction(Objects.requireNonNull(found.getRecordedBy()),
								Objects.requireNonNull(found.getRecordedAt()),
								MeetAndGreetService.latestNote(recordNotes, SafeguardingStaffNoteKind.FINDING)));
		FirstVisitReviewView.Decision decision = (found.getDecision() == null) ? null
				: new FirstVisitReviewView.Decision(FirstVisitReviewDecision.valueOf(found.getDecision()),
						new StaffAction(Objects.requireNonNull(found.getDecidedBy()),
								Objects.requireNonNull(found.getDecidedAt()),
								MeetAndGreetService.latestNote(recordNotes, SafeguardingStaffNoteKind.DECISION)));
		List<MeetAndGreetView.StatusChange> changes = timeline.stream()
			.map(MeetAndGreetService::change)
			.toList();
		List<MeetAndGreetView.StaffNote> shown = withNotes ? recordNotes.stream()
			.map(MeetAndGreetService::staffNote)
			.toList() : null;
		FirstVisitReviewStatus status = FirstVisitReviewStatus.valueOf(found.getStatus());
		return new FirstVisitReviewView(found.id(), status, found.getOccurrenceId(), found.getAssignmentId(),
				found.getProviderId(), found.getCustomerId(), found.getServiceCode(), found.getCategoryCode(),
				found.getVisitNumber(), found.getVisitStartsAt(), found.getVisitEndsAt(), found.getDueBy(),
				overdue(status, found.getDueBy(), now), finding, decision, changes, shown,
				Objects.requireNonNull(found.getCreatedAt()), Objects.requireNonNull(found.getUpdatedAt()),
				found.getVersion());
	}

	/** PENDING and past its due time. */
	static boolean overdue(FirstVisitReviewStatus status, Instant dueBy, Instant now) {
		return status == FirstVisitReviewStatus.PENDING && now.isAfter(dueBy);
	}

}
