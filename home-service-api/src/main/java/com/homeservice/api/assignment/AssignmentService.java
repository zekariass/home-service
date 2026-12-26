package com.homeservice.api.assignment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.assignment.AssignmentIdempotency.Replay;
import com.homeservice.api.assignment.AssignmentIdempotency.Run;
import com.homeservice.api.assignment.CandidateQuery.OccurrenceTarget;
import com.homeservice.api.assignment.CandidateSearch.SlotAssessment;
import com.homeservice.api.assignment.persistence.AssignmentQueries;
import com.homeservice.api.assignment.persistence.AssignmentQueries.AssignmentRow;
import com.homeservice.api.assignment.persistence.AssignmentQueries.End;
import com.homeservice.api.assignment.persistence.AssignmentQueries.Offer;
import com.homeservice.api.assignment.persistence.AssignmentQueries.Override;
import com.homeservice.api.assignment.persistence.AssignmentQueries.Response;
import com.homeservice.api.assignment.persistence.AssignmentQueries.SlotTakenException;
import com.homeservice.api.assignment.persistence.StaffingQueries;
import com.homeservice.api.assignment.persistence.StaffingQueries.RecordRow;
import com.homeservice.api.assignment.persistence.StaffingQueries.SlotRow;
import com.homeservice.api.assignment.persistence.TimeBlockQueries;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.BlockRow;
import com.homeservice.api.assignment.persistence.TimeBlockQueries.NewBlock;
import com.homeservice.api.provider.ProviderCandidateView;
import com.homeservice.api.provider.ProviderDirectory;
import com.homeservice.api.provider.ProviderNotFoundException;
import com.homeservice.api.scheduling.agreement.AgreedServiceView;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.LockReason;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Staff's assignments of providers to team slots (Plan P1.C1; assignment.yaml STATUS DOMAINS, JOB
 * OFFERS, PAY SHOWN UP FRONT, OVERRIDES AND MAKER-CHECKER, CONCURRENCY; Design §8.1, §8.5, §8.6):
 * creating one in its three modes, sending the offer of a candidate, recording the provider's answer
 * given outside the app, withdrawing a candidate or an open offer, and releasing an accepted
 * provider. Every status change goes through {@link AssignmentLifecycle#TABLE} and its
 * StatusHistory, in the transaction that changes the record.
 * <p>
 * Every write takes its locks in one order, so two writes cannot deadlock on them: (0) the
 * assignment's timers (cancelled first), (1) the occurrence's staffing record, (2) the assignment,
 * (3) the provider's work lock (which also expires the provider's stale holds), (4) the provider's
 * time blocks, (5) the occurrence row (scheduling's assignment lock), and last (6) the StatusHistory
 * and the market's AuditLog. A deadlock or a lock wait that was given up anyway is answered as a
 * concurrent change: the caller reloads and retries.
 * <p>
 * The provider's blockers, flags and rank are recomputed on the server for every step that makes
 * or keeps an offer, whatever a UI showed. An override is needed for a provider with flags or who is
 * not RECOMMENDED, and later steps accept only the flags it covered.
 * <p>
 * OPEN-QUESTION (assignment.yaml Q5; https://github.com/zekariass/home-service/pull/50): an
 * override on an enhanced-safeguarding service is maker-checker (P1.C1b-2). It cannot be reached
 * yet: every such visit has the MEET_AND_GREET_NOT_RECORDED blocker, which no override lifts, and
 * this service refuses such an override in any case (fail-closed).
 */
@Service
public class AssignmentService {

	static final String CANDIDATE_HOLD_ACTION = "assignment.candidate-hold";

	static final String WINDOW_OPEN_ACTION = "assignment.offer-window-open";

	static final String RESPONSE_ACTION = "assignment.offer-response";

	static final String CREATE_OPERATION = "createAdminAssignment";

	private static final String SOURCE = "admin";

	private static final String TIMER_SOURCE = "timer";

	private static final Set<AgreementStatus> ASSIGNABLE_AGREEMENTS = Set.of(AgreementStatus.ACTIVE,
			AgreementStatus.TRIAL, AgreementStatus.NOTICE_PERIOD);

	private static final Set<OccurrenceStatus> LEAD_STATUSES = Set.of(OccurrenceStatus.SCHEDULED,
			OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceStatus.EN_ROUTE);

	private static final Set<OccurrenceStatus> HELPER_STATUSES = Set.of(OccurrenceStatus.SCHEDULED,
			OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceStatus.EN_ROUTE, OccurrenceStatus.ARRIVED,
			OccurrenceStatus.IN_PROGRESS);

	private final StaffingQueries staffing;

	private final AssignmentQueries assignments;

	private final TimeBlockQueries blocks;

	private final ProviderTime time;

	private final CandidateSearch search;

	private final AgreementService agreements;

	private final ProviderDirectory providers;

	private final MarketSettings markets;

	private final AssignmentPay pay;

	private final AutomaticRunCoverage automaticRuns;

	private final AssignmentIdempotency idempotency;

	private final Timers timers;

	private final StatusHistory history;

	private final AuditLog audit;

	private final ApplicationEventPublisher events;

	private final TransactionTemplate transaction;

	private final TransactionTemplate readOnly;

	AssignmentService(StaffingQueries staffing, AssignmentQueries assignments, TimeBlockQueries blocks, ProviderTime time,
			CandidateSearch search, AgreementService agreements, ProviderDirectory providers, MarketSettings markets,
			AssignmentPay pay, AutomaticRunCoverage automaticRuns, AssignmentIdempotency idempotency, Timers timers,
			StatusHistory history, AuditLog audit, ApplicationEventPublisher events,
			PlatformTransactionManager transactionManager) {
		this.staffing = staffing;
		this.assignments = assignments;
		this.blocks = blocks;
		this.time = time;
		this.search = search;
		this.agreements = agreements;
		this.providers = providers;
		this.markets = markets;
		this.pay = pay;
		this.automaticRuns = automaticRuns;
		this.idempotency = idempotency;
		this.timers = timers;
		this.history = history;
		this.audit = audit;
		this.events = events;
		this.transaction = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	/**
	 * Assigns a provider to a team slot ({@code createAdminAssignment}). A retry with the same
	 * Idempotency-Key and the same request answers the assignment the first request created, as it
	 * is now.
	 * @param idempotencyKey the request's Idempotency-Key, scoped to the staff user
	 * @param path the request path, part of the key's fingerprint
	 * @throws com.homeservice.api.scheduling.agreement.OccurrenceNotFoundException if the market has no
	 * such occurrence
	 * @throws StaffingNotFoundException if it never had a staffing record and is no longer open
	 * @throws OptimisticLockingFailureException if {@code lockVersion} is stale, or another request
	 * changed the record at the same time
	 * @throws AutomaticRunActiveException if an automatic run covers the slot
	 * @throws AssignmentStateConflictException if the slot is not OPEN or the occurrence does not allow it
	 * @throws ProviderHoldConflictException if the provider's time is held or committed elsewhere
	 * @throws InvalidAssignmentInputException for the 422 cases of the contract
	 * @throws IdempotencyRequestInProgressException while the first request with the key runs
	 * @throws IdempotencyKeyReusedException if the key was used with another path or body
	 */
	public AssignmentView create(NewAssignment input, UUID staffUserId, String idempotencyKey, String path) {
		AssignmentIdempotency.Start start = this.idempotency.start(new AssignmentIdempotency.Request(staffUserId,
				CREATE_OPERATION, idempotencyKey, "POST", path, input.toString()));
		if (start instanceof Replay replay) {
			return get(replay.assignmentId());
		}
		Run run = (Run) start;
		UUID created;
		try {
			created = concurrent(() -> this.transaction.execute(status -> createIn(input, staffUserId)));
		}
		catch (RuntimeException ex) {
			this.idempotency.abandon(run);
			throw ex;
		}
		this.idempotency.complete(run, 201, created);
		return get(created);
	}

	/**
	 * An assignment, with its hold, response, pay, override and history.
	 * @throws AssignmentNotFoundException if the current market has none with this ID
	 */
	public AssignmentView get(UUID assignmentId) {
		return Objects.requireNonNull(this.readOnly.execute(status -> view(row(assignmentId))));
	}

	/**
	 * Sends the offer of a CANDIDATE_IDENTIFIED assignment ({@code offerAdminAssignment}). A candidate
	 * hold that ended lapses the assignment in a transaction that commits, and the call is then
	 * refused with 409.
	 */
	public AssignmentView offer(UUID assignmentId, long lockVersion, boolean alsoSms, UUID staffUserId) {
		return step(assignmentId, () -> offerIn(assignmentId, lockVersion, alsoSms, staffUserId));
	}

	/** Records the provider's answer given outside the app ({@code recordAdminAssignmentResponse}). */
	public AssignmentView recordResponse(UUID assignmentId, AssignmentAnswer answer, UUID staffUserId) {
		return step(assignmentId, () -> respondIn(assignmentId, answer, staffUserId));
	}

	/** Withdraws a candidate or an open offer ({@code cancelAdminAssignment}). */
	public AssignmentView cancel(UUID assignmentId, AssignmentEnding ending, UUID staffUserId) {
		return step(assignmentId, () -> cancelIn(assignmentId, ending, staffUserId));
	}

	/** Releases an ACCEPTED provider without a replacement ({@code releaseAdminAssignment}). */
	public AssignmentView release(UUID assignmentId, AssignmentEnding ending, UUID staffUserId) {
		return step(assignmentId, () -> releaseIn(assignmentId, ending, staffUserId));
	}

	// ---- Timers (SYSTEM), each in its timer's transaction ----

	/** The candidate hold's deadline: a CANDIDATE_IDENTIFIED assignment whose hold ended lapses. */
	void candidateHoldDue(UUID assignmentId) {
		this.transaction.executeWithoutResult(status -> candidateHoldDueIn(assignmentId));
	}

	private void candidateHoldDueIn(UUID assignmentId) {
		Optional<AssignmentRow> seen = this.assignments.find(assignmentId);
		if (seen.isEmpty()) {
			return;
		}
		lockRecord(seen.get().occurrenceId());
		AssignmentRow row = lockRow(assignmentId);
		if (AssignmentStatus.valueOf(row.status()) != AssignmentStatus.CANDIDATE_IDENTIFIED) {
			return;
		}
		this.time.lock(row.providerId());
		if (holdActive(row)) {
			return;
		}
		end(row, AssignmentEvent.LAPSE, ProviderTime.SYSTEM, AssignmentEndReason.CANDIDATE_HOLD_LAPSED, null, null,
				null, TIMER_SOURCE);
	}

	/** The end of the quiet hours: an OFFERED assignment's response window opens. */
	void windowOpenDue(UUID assignmentId) {
		this.transaction.executeWithoutResult(status -> windowOpenDueIn(assignmentId));
	}

	private void windowOpenDueIn(UUID assignmentId) {
		Optional<AssignmentRow> seen = this.assignments.find(assignmentId);
		if (seen.isEmpty()) {
			return;
		}
		lockRecord(seen.get().occurrenceId());
		AssignmentRow row = lockRow(assignmentId);
		if (AssignmentStatus.valueOf(row.status()) != AssignmentStatus.OFFERED) {
			return;
		}
		change(row, AssignmentEvent.OPEN_WINDOW, ProviderTime.SYSTEM, AssignmentLifecycle.Context.NONE, TIMER_SOURCE,
				null);
	}

	/** {@code respondBy}: an open offer without an answer expires. */
	void responseDue(UUID assignmentId) {
		this.transaction.executeWithoutResult(status -> responseDueIn(assignmentId));
	}

	private void responseDueIn(UUID assignmentId) {
		Optional<AssignmentRow> seen = this.assignments.find(assignmentId);
		if (seen.isEmpty()) {
			return;
		}
		lockRecord(seen.get().occurrenceId());
		AssignmentRow row = lockRow(assignmentId);
		Offer offer = row.offer();
		if (!AssignmentStatus.valueOf(row.status()).open() || offer == null
				|| this.time.now().isBefore(offer.respondBy())) {
			return;
		}
		this.time.lock(row.providerId());
		end(row, AssignmentEvent.EXPIRE, ProviderTime.SYSTEM, AssignmentEndReason.RESPONSE_WINDOW_PASSED, null, null,
				null, TIMER_SOURCE);
	}

	// ---- Create ----

	private UUID createIn(NewAssignment input, UUID staffUserId) {
		Instant now = this.time.now();
		UUID occurrenceId = input.occurrenceId();
		OccurrenceView occurrence = this.agreements.occurrence(occurrenceId);
		RecordRow record = lockOrCreateRecord(occurrence, input.lockVersion(), now);
		requireVersion(record.version(), input.lockVersion(), "Staffing record " + occurrenceId);
		this.automaticRuns.requireNone(occurrenceId, input.slotId());
		SlotRow slot = this.staffing.slot(input.slotId())
			.filter(found -> found.occurrenceId().equals(occurrenceId) && found.removedAt() == null)
			.orElseThrow(() -> new InvalidAssignmentInputException("The occurrence has no such slot.", "/slotId",
					"unknown_slot"));
		AssignmentRole role = AssignmentRole.valueOf(slot.role());
		if (!occurrenceAllows(occurrence, role, now)) {
			throw new AssignmentStateConflictException();
		}
		List<AssignmentRow> onOccurrence = this.assignments.forOccurrence(occurrenceId);
		boolean taken = onOccurrence.stream()
			.anyMatch(other -> other.slotId().equals(slot.id())
					&& (AssignmentStatus.valueOf(other.status()).pending() || other.status().equals("ACCEPTED")));
		if (taken) {
			throw new AssignmentStateConflictException();
		}
		requireAgreementActive(occurrence);
		if (this.providers.find(input.providerId()).isEmpty()) {
			throw new ProviderNotFoundException(input.providerId());
		}

		UUID assignmentId = UuidV7.next();
		this.time.lock(input.providerId());
		SlotAssessment assessment = this.search.assessForSlot(new OccurrenceTarget(occurrenceId, slot.id()),
				input.providerId(), staffUserId, null);
		requireAssignable(assessment);
		Override override = override(assessment, input.override(), staffUserId, now);
		AssignmentProperties.Market settings = this.markets.current().settings();
		AssignmentProperties.Offers offers = settings.offers();
		AgreedServiceView agreed = this.agreements.agreedService(occurrence.agreementId()).orElseThrow();
		AssignmentPay.Evaluated evaluated = this.pay.evaluate(offers.payBookKey(), assignmentId, occurrenceId,
				agreed.serviceCode() + "." + agreed.variantCode(), skill(slot, assessment),
				level(skill(slot, assessment), assessment), occurrence.startsAt(), occurrence.endsAt(),
				occurrence.timeZone(), now);

		OfferTiming timing = null;
		if (input.mode() == AssignmentMode.OFFER) {
			timing = OfferTiming.at(now, occurrence.startsAt(), occurrence.timeZone(), offers);
			if (!timing.usable()) {
				throw new InvalidAssignmentInputException("It is too late to offer this job; record the answer instead.",
						"/mode", "too_late_to_offer");
			}
		}
		NewAssignment.RecordedAcceptance accepted = input.response();
		if (accepted != null && accepted.respondedAt().isAfter(now)) {
			throw new InvalidAssignmentInputException("The time is in the future.", "/response/respondedAt",
					"in_future");
		}
		Instant holdExpires = (timing != null) ? timing.respondBy() : now.plus(offers.candidateHold());
		BlockRow hold = this.time.placeHold(new NewBlock(input.providerId(), ProviderTime.HOLD_KIND,
				ProviderHoldOwnerType.ASSIGNMENT.name(), assignmentId, null, occurrence.startsAt(),
				occurrence.endsAt(), settings.travelBufferMinutes(), ProviderHoldStatus.ACTIVE.name(), holdExpires),
				SOURCE);

		Actor staff = Actor.staff(staffUserId.toString());
		UUID marketId = MarketScope.require();
		this.history.recordTransition(StatusChange.created(AssignmentLifecycle.RECORD_TYPE, assignmentId, marketId,
				AssignmentStatus.CANDIDATE_IDENTIFIED, input.mode().name(), staff, SOURCE, null, now));
		AssignmentStatus status = AssignmentStatus.CANDIDATE_IDENTIFIED;
		TransitionResult<AssignmentStatus, AssignmentEvent> result = null;
		Offer offer = null;
		Response response = null;
		UUID commitmentId = null;
		boolean allows = occurrenceAllows(occurrence, role, now);
		switch (input.mode()) {
			case IDENTIFY_CANDIDATE -> {
			}
			case OFFER -> {
				OfferTiming offered = Objects.requireNonNull(timing);
				result = apply(status, offered.quiet() ? AssignmentEvent.OFFER_DEFERRED : AssignmentEvent.OFFER, staff,
						new AssignmentLifecycle.Context(true, true, offered.quiet(), true, allows));
				offer = new Offer(now, offered.windowOpensAt(), offered.respondBy(), input.alsoSms());
			}
			case RECORD_ACCEPTANCE -> {
				NewAssignment.RecordedAcceptance answer = Objects.requireNonNull(accepted);
				result = apply(status, AssignmentEvent.RECORD_ACCEPTANCE, staff,
						new AssignmentLifecycle.Context(true, true, false, true, allows));
				this.time.end(hold, HoldEvent.CONVERT, null, SOURCE);
				commitmentId = this.time.commit(input.providerId(), assignmentId, occurrence.startsAt(),
						occurrence.endsAt(), hold.bufferMinutes()).id();
				response = new Response(RecordedResponse.ACCEPTED.name(), answer.channel().name(),
						answer.respondedAt(), now, staffUserId, null);
			}
		}
		if (result != null) {
			status = result.to();
		}
		Integer distanceKm = (assessment.distanceMeters() != null)
				? (int) Math.ceil(assessment.distanceMeters() / 1000.0) : null;
		AssignmentRow row = new AssignmentRow(assignmentId, occurrenceId, slot.id(), input.providerId(), role.name(),
				status.name(), input.mode().name(), staffUserId, offer, hold.id(), commitmentId, response,
				evaluated.pay(), override, null, distanceKm, null, input.note(), 0, now);
		try {
			this.assignments.insert(row, evaluated.lines(), now);
		}
		catch (SlotTakenException ex) {
			throw new AssignmentStateConflictException();
		}
		if (status == AssignmentStatus.ACCEPTED) {
			this.agreements.lock(occurrenceId, LockReason.ASSIGNED);
		}
		scheduleTimers(row, hold);
		this.staffing.touch(occurrenceId, now);
		if (result != null) {
			this.history.recordTransition(AssignmentLifecycle.RECORD_TYPE, assignmentId, marketId, result, SOURCE, null,
					now);
		}
		Map<String, Object> details = details(row);
		details.put("mode", input.mode().name());
		appendAudit(staff, "assignment.create", row, details);
		this.events.publishEvent(new AssignmentStatusChanged(UuidV7.next(), marketId, assignmentId, occurrenceId,
				slot.id(), input.providerId(), role, null, status, offer != null && offer.smsRequested()));
		if (status == AssignmentStatus.ACCEPTED) {
			teamChanged(occurrenceId);
		}
		return assignmentId;
	}

	// ---- Steps ----

	/** The outcome of a step's transaction: done, or the assignment lapsed and the step is refused. */
	private sealed interface Outcome permits Done, Lapsed {

	}

	private record Done() implements Outcome {

	}

	private record Lapsed() implements Outcome {

	}

	private AssignmentView step(UUID assignmentId, Supplier<Outcome> work) {
		Outcome outcome = concurrent(() -> this.transaction.execute(status -> work.get()));
		if (outcome instanceof Lapsed) {
			throw new AssignmentStateConflictException();
		}
		return get(assignmentId);
	}

	private Outcome offerIn(UUID assignmentId, long lockVersion, boolean alsoSms, UUID staffUserId) {
		AssignmentRow seen = row(assignmentId);
		TimerTarget target = TimerTarget.of(AssignmentLifecycle.RECORD_TYPE, assignmentId);
		this.timers.cancel(target, CANDIDATE_HOLD_ACTION);
		lockRecord(seen.occurrenceId());
		AssignmentRow row = lockRow(assignmentId);
		requireVersion(row.version(), lockVersion, "Assignment " + assignmentId);
		if (AssignmentStatus.valueOf(row.status()) != AssignmentStatus.CANDIDATE_IDENTIFIED) {
			throw new AssignmentStateConflictException();
		}
		Instant now = this.time.now();
		OccurrenceView occurrence = this.agreements.occurrence(row.occurrenceId());
		AssignmentRole role = AssignmentRole.valueOf(row.role());
		if (!occurrenceAllows(occurrence, role, now)) {
			throw new AssignmentStateConflictException();
		}
		this.time.lock(row.providerId());
		if (!holdActive(row)) {
			end(row, AssignmentEvent.LAPSE, ProviderTime.SYSTEM, AssignmentEndReason.CANDIDATE_HOLD_LAPSED, null, null,
					null, SOURCE);
			return new Lapsed();
		}
		requireAgreementActive(occurrence);
		recheck(row, staffUserId);
		OfferTiming timing = OfferTiming.at(now, occurrence.startsAt(), occurrence.timeZone(),
				this.markets.current().settings().offers());
		if (!timing.usable()) {
			throw new InvalidAssignmentInputException("It is too late to offer this job; record the answer instead.",
					"", "too_late_to_offer");
		}
		Actor staff = Actor.staff(staffUserId.toString());
		BlockRow hold = this.blocks.find(Objects.requireNonNull(row.holdId())).orElseThrow();
		if (!this.blocks.extendHold(hold.id(), hold.version(), timing.respondBy(), now)) {
			throw new OptimisticLockingFailureException("Hold " + hold.id() + " changed meanwhile");
		}
		AssignmentRow updated = change(row.withOffer(new Offer(now, timing.windowOpensAt(), timing.respondBy(), alsoSms)),
				timing.quiet() ? AssignmentEvent.OFFER_DEFERRED : AssignmentEvent.OFFER, staff,
				new AssignmentLifecycle.Context(true, true, timing.quiet(), true, true), SOURCE, null);
		scheduleTimers(updated, hold);
		appendAudit(staff, "assignment.offer", updated, details(updated));
		return new Done();
	}

	private Outcome respondIn(UUID assignmentId, AssignmentAnswer answer, UUID staffUserId) {
		AssignmentRow seen = row(assignmentId);
		cancelTimers(assignmentId);
		lockRecord(seen.occurrenceId());
		AssignmentRow row = lockRow(assignmentId);
		requireVersion(row.version(), answer.lockVersion(), "Assignment " + assignmentId);
		Instant now = this.time.now();
		if (answer.respondedAt().isAfter(now)) {
			throw new InvalidAssignmentInputException("The time is in the future.", "/respondedAt", "in_future");
		}
		AssignmentStatus status = AssignmentStatus.valueOf(row.status());
		Actor staff = Actor.staff(staffUserId.toString());
		Response response = new Response(answer.response().name(), answer.channel().name(), answer.respondedAt(), now,
				staffUserId, (answer.declineReasonCode() != null) ? answer.declineReasonCode().name() : null);
		AssignmentRow answered = row.withResponse(response).withNote(noteOf(row, answer.note()));
		switch (answer.response()) {
			case DECLINED -> {
				if (!status.pending()) {
					throw new AssignmentStateConflictException();
				}
				this.time.lock(row.providerId());
				AssignmentRow declined = end(answered,
						(status == AssignmentStatus.CANDIDATE_IDENTIFIED) ? AssignmentEvent.RECORD_DECLINE
								: AssignmentEvent.DECLINE,
						staff, AssignmentEndReason.PROVIDER_DECLINED, null, staffUserId, null, SOURCE);
				appendAudit(staff, "assignment.record-response", declined, details(declined));
				return new Done();
			}
			case NO_RESPONSE -> {
				if (!status.open()) {
					throw new AssignmentStateConflictException();
				}
				this.time.lock(row.providerId());
				AssignmentRow expired = end(answered, AssignmentEvent.EXPIRE, staff,
						AssignmentEndReason.NO_RESPONSE_RECORDED, null, staffUserId, null, SOURCE);
				appendAudit(staff, "assignment.record-response", expired, details(expired));
				return new Done();
			}
			case ACCEPTED -> {
				if (!status.pending()) {
					throw new AssignmentStateConflictException();
				}
			}
		}
		OccurrenceView occurrence = this.agreements.occurrence(row.occurrenceId());
		AssignmentRole role = AssignmentRole.valueOf(row.role());
		if (!occurrenceAllows(occurrence, role, now)) {
			throw new AssignmentStateConflictException();
		}
		this.time.lock(row.providerId());
		if (!holdActive(row)) {
			end(row, (status == AssignmentStatus.CANDIDATE_IDENTIFIED) ? AssignmentEvent.LAPSE : AssignmentEvent.EXPIRE,
					ProviderTime.SYSTEM,
					(status == AssignmentStatus.CANDIDATE_IDENTIFIED) ? AssignmentEndReason.CANDIDATE_HOLD_LAPSED
							: AssignmentEndReason.RESPONSE_WINDOW_PASSED,
					null, null, null, SOURCE);
			return new Lapsed();
		}
		requireAgreementActive(occurrence);
		recheck(row, staffUserId);
		BlockRow hold = this.blocks.find(Objects.requireNonNull(row.holdId())).orElseThrow();
		this.time.end(hold, HoldEvent.CONVERT, null, SOURCE);
		UUID commitmentId = this.time.commit(row.providerId(), row.id(), occurrence.startsAt(), occurrence.endsAt(),
				hold.bufferMinutes()).id();
		AssignmentRow updated = change(answered.withCommitment(commitmentId),
				(status == AssignmentStatus.CANDIDATE_IDENTIFIED) ? AssignmentEvent.RECORD_ACCEPTANCE
						: AssignmentEvent.ACCEPT,
				staff, new AssignmentLifecycle.Context(true, true, false, true, true), SOURCE, null);
		this.agreements.lock(row.occurrenceId(), LockReason.ASSIGNED);
		appendAudit(staff, "assignment.record-response", updated, details(updated));
		teamChanged(row.occurrenceId());
		return new Done();
	}

	private Outcome cancelIn(UUID assignmentId, AssignmentEnding ending, UUID staffUserId) {
		AssignmentRow seen = row(assignmentId);
		cancelTimers(assignmentId);
		lockRecord(seen.occurrenceId());
		AssignmentRow row = lockRow(assignmentId);
		requireVersion(row.version(), ending.lockVersion(), "Assignment " + assignmentId);
		Actor staff = Actor.staff(staffUserId.toString());
		if (!AssignmentStatus.valueOf(row.status()).pending()) {
			throw new AssignmentStateConflictException();
		}
		this.time.lock(row.providerId());
		AssignmentRow ended = end(row.withNote(noteOf(row, ending.note())), AssignmentEvent.CANCEL, staff,
				AssignmentEndReason.WITHDRAWN_BY_STAFF, ending.reasonCode(), staffUserId, null, SOURCE);
		appendAudit(staff, "assignment.cancel", ended, details(ended));
		return new Done();
	}

	private Outcome releaseIn(UUID assignmentId, AssignmentEnding ending, UUID staffUserId) {
		AssignmentRow seen = row(assignmentId);
		lockRecord(seen.occurrenceId());
		AssignmentRow row = lockRow(assignmentId);
		requireVersion(row.version(), ending.lockVersion(), "Assignment " + assignmentId);
		if (AssignmentStatus.valueOf(row.status()) != AssignmentStatus.ACCEPTED) {
			throw new AssignmentStateConflictException();
		}
		Instant now = this.time.now();
		OccurrenceView occurrence = this.agreements.occurrence(row.occurrenceId());
		boolean allows = occurrenceAllows(occurrence, AssignmentRole.valueOf(row.role()), now);
		Actor staff = Actor.staff(staffUserId.toString());
		AssignmentRow updated = change(row.withNote(noteOf(row, ending.note()))
			.withEnd(new End(now, AssignmentEndReason.RELEASED_BY_STAFF.name(), ending.reasonCode().name(), null,
					staffUserId)),
				AssignmentEvent.RELEASE, staff, new AssignmentLifecycle.Context(false, true, false, true, allows), SOURCE,
				ending.reasonCode().name());
		this.time.lock(row.providerId());
		if (row.commitmentId() != null) {
			this.blocks.endCommitment(row.commitmentId(), AssignmentEndReason.RELEASED_BY_STAFF.name(), now);
		}
		boolean stillAssigned = this.assignments.forOccurrence(row.occurrenceId())
			.stream()
			.anyMatch(other -> other.status().equals(AssignmentStatus.ACCEPTED.name()));
		if (!stillAssigned) {
			this.agreements.unlock(row.occurrenceId(), LockReason.ASSIGNED);
		}
		appendAudit(staff, "assignment.release", updated, details(updated));
		teamChanged(row.occurrenceId());
		return new Done();
	}

	// ---- Shared steps ----

	/**
	 * Ends a pending assignment (DECLINED, EXPIRED or CANCELLED) through the table, releasing its hold
	 * if it is still ACTIVE; the caller holds the provider's lock.
	 */
	private AssignmentRow end(AssignmentRow row, AssignmentEvent event, Actor actor, AssignmentEndReason reason,
			@Nullable StaffEndReasonCode staffReason, @Nullable UUID endedBy, @Nullable String withdrawal,
			String source) {
		Instant now = this.time.now();
		AssignmentRow updated = change(row.withEnd(new End(now, reason.name(),
				(staffReason != null) ? staffReason.name() : null, withdrawal, endedBy)), event, actor,
				AssignmentLifecycle.Context.NONE, source, (staffReason != null) ? staffReason.name() : reason.name());
		if (row.holdId() != null) {
			Optional<BlockRow> hold = this.blocks.find(row.holdId());
			if (hold.isPresent() && hold.get().active()) {
				this.time.end(hold.get(), HoldEvent.RELEASE, reason.name(), source);
			}
		}
		return updated;
	}

	/**
	 * Changes a stored assignment's status through {@link AssignmentLifecycle#TABLE}, in the caller's
	 * transaction and under the caller's locks: the row with its other changed fields and its new
	 * status (optimistic on its version), the staffing record's version, the StatusHistory entry and
	 * the {@link AssignmentStatusChanged} event. The one path every status change of a stored
	 * assignment takes.
	 * @throws TransitionRejectedException if the table has no such row, the actor is not allowed or
	 * the guard fails
	 */
	Changed transition(AssignmentRow row, AssignmentEvent event, Actor actor, AssignmentLifecycle.Context context,
			String source, @Nullable String reason) {
		Instant now = this.time.now();
		TransitionResult<AssignmentStatus, AssignmentEvent> result = AssignmentLifecycle.TABLE
			.apply(AssignmentStatus.valueOf(row.status()), event, actor, context);
		AssignmentRow updated;
		try {
			updated = this.assignments.update(row.withStatus(result.to().name()), now);
		}
		catch (SlotTakenException ex) {
			throw new AssignmentStateConflictException();
		}
		finish(updated, result, source, reason, now);
		return new Changed(updated, result);
	}

	/** A stored assignment after {@link #transition}, with the table's result. */
	record Changed(AssignmentRow row, TransitionResult<AssignmentStatus, AssignmentEvent> result) {

	}

	/** {@link #transition}, with a refusal answered as 409 {@code assignment-state-conflict}. */
	private AssignmentRow change(AssignmentRow row, AssignmentEvent event, Actor actor,
			AssignmentLifecycle.Context context, String source, @Nullable String reason) {
		try {
			return transition(row, event, actor, context, source, reason).row();
		}
		catch (TransitionRejectedException ex) {
			throw new AssignmentStateConflictException();
		}
	}

	/** After a transition: the record's version, the StatusHistory and the event. */
	private void finish(AssignmentRow row, TransitionResult<AssignmentStatus, AssignmentEvent> result, String source,
			@Nullable String reason, Instant now) {
		this.staffing.touch(row.occurrenceId(), now);
		UUID marketId = MarketScope.require();
		this.history.recordTransition(AssignmentLifecycle.RECORD_TYPE, row.id(), marketId, result, source, reason, now);
		Offer offer = row.offer();
		this.events.publishEvent(new AssignmentStatusChanged(UuidV7.next(), marketId, row.id(), row.occurrenceId(),
				row.slotId(), row.providerId(), AssignmentRole.valueOf(row.role()), result.from(), result.to(),
				offer != null && offer.smsRequested()));
	}

	private void teamChanged(UUID occurrenceId) {
		UUID lead = this.assignments.forOccurrence(occurrenceId)
			.stream()
			.filter(other -> other.status().equals(AssignmentStatus.ACCEPTED.name())
					&& other.role().equals(AssignmentRole.LEAD.name()))
			.map(AssignmentRow::id)
			.findFirst()
			.orElse(null);
		this.events.publishEvent(new OccurrenceTeamChanged(UuidV7.next(), MarketScope.require(), occurrenceId, lead));
	}

	private void scheduleTimers(AssignmentRow row, BlockRow hold) {
		TimerTarget target = TimerTarget.of(AssignmentLifecycle.RECORD_TYPE, row.id());
		Offer offer = row.offer();
		switch (AssignmentStatus.valueOf(row.status())) {
			case CANDIDATE_IDENTIFIED -> this.timers.schedule(TimerRequest
				.of(target, CANDIDATE_HOLD_ACTION, Objects.requireNonNull(hold.expiresAt()))
				.withIdempotencyKey(CANDIDATE_HOLD_ACTION + ":" + row.id()));
			case OFFERED -> {
				this.timers.schedule(TimerRequest
					.of(target, WINDOW_OPEN_ACTION, Objects.requireNonNull(offer).windowOpensAt())
					.withIdempotencyKey(WINDOW_OPEN_ACTION + ":" + row.id()));
				this.timers.schedule(TimerRequest.of(target, RESPONSE_ACTION, offer.respondBy())
					.withIdempotencyKey(RESPONSE_ACTION + ":" + row.id()));
			}
			case AWAITING_RESPONSE -> this.timers.schedule(TimerRequest
				.of(target, RESPONSE_ACTION, Objects.requireNonNull(offer).respondBy())
				.withIdempotencyKey(RESPONSE_ACTION + ":" + row.id()));
			default -> {
			}
		}
	}

	private void cancelTimers(UUID assignmentId) {
		TimerTarget target = TimerTarget.of(AssignmentLifecycle.RECORD_TYPE, assignmentId);
		this.timers.cancel(target, CANDIDATE_HOLD_ACTION);
		this.timers.cancel(target, WINDOW_OPEN_ACTION);
		this.timers.cancel(target, RESPONSE_ACTION);
	}

	/**
	 * The blockers and flags again, for a later step: any blocker refuses it, and so does a flag the
	 * override did not cover (or any flag, without an override).
	 */
	private void recheck(AssignmentRow row, UUID staffUserId) {
		SlotAssessment assessment = this.search.assessForSlot(new OccurrenceTarget(row.occurrenceId(), row.slotId()),
				row.providerId(), staffUserId, row.id());
		requireAssignable(assessment);
		List<String> covered = (row.override() != null) ? row.override().flags() : List.of();
		boolean uncovered = assessment.flags().stream().anyMatch(flag -> !covered.contains(flag.name()));
		if (uncovered) {
			throw new InvalidAssignmentInputException("The override does not cover the provider's flags now.",
					"/override", "override_not_covering");
		}
	}

	private void requireAssignable(SlotAssessment assessment) {
		if (!assessment.found()) {
			throw new InvalidAssignmentInputException("The provider cannot be assigned to this slot.", "/providerId",
					"provider_not_assignable");
		}
		if (!assessment.blockers().isEmpty()) {
			List<InvalidAssignmentInputException.InputError> errors = new ArrayList<>();
			errors.add(new InvalidAssignmentInputException.InputError("/providerId", "provider_not_assignable"));
			assessment.blockers()
				.forEach(blocker -> errors.add(new InvalidAssignmentInputException.InputError("/providerId",
						blocker.name().toLowerCase(java.util.Locale.ROOT))));
			throw new InvalidAssignmentInputException("The provider cannot be assigned to this slot.", errors);
		}
	}

	/** The override an assignment needs, from the one sent, or null when none is needed. */
	private @Nullable Override override(SlotAssessment assessment, NewAssignment.@Nullable OverrideInput sent,
			UUID staffUserId, Instant now) {
		boolean needed = !assessment.flags().isEmpty() || !assessment.recommended();
		if (!needed) {
			return null;
		}
		if (sent == null) {
			throw new InvalidAssignmentInputException("An override reason is required for this provider.", "/override",
					"override_reason_required");
		}
		String tier = assessment.target().riskTierCode();
		if (this.markets.needsMeetAndGreet(tier, tier)) {
			// Fail-closed (Q5): an enhanced-tier override is maker-checker, which P1.C1b-2 builds.
			throw new InvalidAssignmentInputException("The provider cannot be assigned to this slot.",
					List.of(new InvalidAssignmentInputException.InputError("/providerId", "provider_not_assignable"),
							new InvalidAssignmentInputException.InputError("/providerId",
									"meet_and_greet_not_recorded")));
		}
		return new Override(sent.reasonCode().name(), assessment.flags().stream().map(Enum::name).toList(),
				assessment.recommended(), assessment.rank(), sent.note(), staffUserId, now, null);
	}

	/** The skill the slot is paid for: its own, or the provider's only skill of the category. */
	private static String skill(SlotRow slot, SlotAssessment assessment) {
		if (slot.skillCode() != null) {
			return slot.skillCode();
		}
		List<CandidateSearchView.Skill> skills = assessment.skills();
		if (skills.size() > 1) {
			throw new InvalidAssignmentInputException("Set the slot's skill first: the provider has several.",
					"/slotId", "slot_skill_required");
		}
		if (skills.isEmpty()) {
			throw new InvalidAssignmentInputException("No pay can be shown for this job.", "/providerId",
					"pay_not_available");
		}
		return skills.get(0).code();
	}

	private static @Nullable String level(String skill, SlotAssessment assessment) {
		return assessment.skills()
			.stream()
			.filter(candidate -> candidate.code().equals(skill))
			.findFirst()
			.map(CandidateSearchView.Skill::certificationLevel)
			.orElse(null);
	}

	private boolean holdActive(AssignmentRow row) {
		if (row.holdId() == null) {
			return false;
		}
		return this.blocks.find(row.holdId()).map(BlockRow::active).orElse(false);
	}

	/**
	 * Whether the occurrence lets this role be staffed or released now: a LEAD while it is SCHEDULED,
	 * PROVIDER_CONFIRMED or EN_ROUTE, a HELPER also while ARRIVED or IN_PROGRESS, and not after its end.
	 */
	static boolean occurrenceAllows(OccurrenceView occurrence, AssignmentRole role, Instant now) {
		Set<OccurrenceStatus> allowed = (role == AssignmentRole.LEAD) ? LEAD_STATUSES : HELPER_STATUSES;
		return allowed.contains(occurrence.status()) && occurrence.endsAt().isAfter(now);
	}

	private void requireAgreementActive(OccurrenceView occurrence) {
		AgreementView agreement = this.agreements.get(occurrence.agreementId());
		if (!ASSIGNABLE_AGREEMENTS.contains(agreement.status())) {
			throw new InvalidAssignmentInputException("The agreement is not active.", "", "agreement_not_active");
		}
	}

	private RecordRow lockOrCreateRecord(OccurrenceView occurrence, long lockVersion, Instant now) {
		if (this.staffing.find(occurrence.id()).isEmpty()) {
			if (!occurrence.status().isOpen()) {
				throw new StaffingNotFoundException(occurrence.id());
			}
			requireVersion(0, lockVersion, "Staffing record " + occurrence.id());
			this.staffing.insertDefault(occurrence.id(), occurrence.agreementId(), now);
		}
		return this.staffing.lock(occurrence.id()).orElseThrow();
	}

	private void lockRecord(UUID occurrenceId) {
		this.staffing.lock(occurrenceId).orElseThrow();
	}

	private AssignmentRow row(UUID assignmentId) {
		return this.assignments.find(assignmentId).orElseThrow(() -> new AssignmentNotFoundException(assignmentId));
	}

	private AssignmentRow lockRow(UUID assignmentId) {
		return this.assignments.lock(assignmentId).orElseThrow(() -> new AssignmentNotFoundException(assignmentId));
	}

	private static void requireVersion(long actual, long expected, String what) {
		if (actual != expected) {
			throw new OptimisticLockingFailureException(what + " is at version " + actual + ", not " + expected);
		}
	}

	private static @Nullable String noteOf(AssignmentRow row, @Nullable String sent) {
		return (sent != null) ? sent : row.note();
	}

	private static TransitionResult<AssignmentStatus, AssignmentEvent> apply(AssignmentStatus from,
			AssignmentEvent event, Actor actor, AssignmentLifecycle.Context context) {
		try {
			return AssignmentLifecycle.TABLE.apply(from, event, actor, context);
		}
		catch (TransitionRejectedException ex) {
			throw new AssignmentStateConflictException();
		}
	}

	/** The AuditLog details of an assignment step: codes and IDs, never the notes. */
	private static Map<String, Object> details(AssignmentRow row) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("occurrenceId", row.occurrenceId().toString());
		details.put("slotId", row.slotId().toString());
		details.put("providerId", row.providerId().toString());
		details.put("role", row.role());
		details.put("status", row.status());
		Override override = row.override();
		if (override != null) {
			details.put("overrideReasonCode", override.reasonCode());
			details.put("overrideFlags", override.flags());
			details.put("overrideRecommended", override.recommended());
			if (override.rank() != null) {
				details.put("overrideRank", override.rank());
			}
		}
		Response response = row.response();
		if (response != null) {
			details.put("response", response.response());
			details.put("responseChannel", response.channel());
		}
		End end = row.end();
		if (end != null) {
			details.put("endReason", end.reason());
			if (end.staffReasonCode() != null) {
				details.put("staffReasonCode", end.staffReasonCode());
			}
		}
		return details;
	}

	/** The AuditLog entry, the last write of the transaction (lock-order step 6). */
	private void appendAudit(Actor actor, String action, AssignmentRow row, Map<String, Object> details) {
		this.audit.append(new AuditRecord(actor, action, AssignmentLifecycle.RECORD_TYPE, row.id().toString(),
				MarketScope.require(), details));
	}

	/** Runs a write, answering a deadlock or a given-up lock wait as a concurrent change (409). */
	private static <T> T concurrent(Supplier<@Nullable T> work) {
		try {
			return Objects.requireNonNull(work.get());
		}
		catch (PessimisticLockingFailureException ex) {
			throw new OptimisticLockingFailureException("Another request changed the staffing at the same time", ex);
		}
	}

	// ---- Views ----

	private AssignmentView view(AssignmentRow row) {
		ProviderCandidateView provider = this.providers.find(row.providerId()).orElseThrow();
		ProviderHoldView hold = (row.holdId() != null)
				? this.blocks.find(row.holdId()).filter(block -> block.holdStatus() != null).map(ProviderTime::view)
					.orElse(null)
				: null;
		Response response = row.response();
		AssignmentView.Response responseView = (response != null)
				? new AssignmentView.Response(RecordedResponse.valueOf(response.response()),
						ResponseChannel.valueOf(response.channel()), response.respondedAt(), response.recordedAt(),
						response.recordedBy(), (response.declineReasonCode() != null)
								? JobDeclineReasonCode.valueOf(response.declineReasonCode()) : null)
				: null;
		AssignmentQueries.Pay stored = row.pay();
		AssignmentView.Pay payView = new AssignmentView.Pay(stored.total(),
				this.assignments.payLines(row.id())
					.stream()
					.map(line -> new AssignmentView.PayLine(line.type(), line.amount(), line.paidMinutes()))
					.toList(),
				stored.publicHoliday(), stored.payBookRef(), stored.payBookHash(), stored.evaluatedAt());
		Override override = row.override();
		AssignmentView.Override overrideView = (override != null)
				? new AssignmentView.Override(OverrideReasonCode.valueOf(override.reasonCode()),
						override.flags().stream().map(CandidateFlagCode::valueOf).toList(), override.recommended(),
						override.rank(), override.note(), override.requestedBy(), override.requestedAt(),
						override.approvalId())
				: null;
		End end = row.end();
		AssignmentView.End endView = (end != null)
				? new AssignmentView.End(end.at(), AssignmentEndReason.valueOf(end.reason()),
						(end.staffReasonCode() != null) ? StaffEndReasonCode.valueOf(end.staffReasonCode()) : null,
						end.withdrawalReasonCode(), end.endedBy())
				: null;
		List<AssignmentView.HistoryEntry> entries = this.history
			.timeline(MarketScope.require(), AssignmentLifecycle.RECORD_TYPE, row.id())
			.stream()
			.map(entry -> new AssignmentView.HistoryEntry(
					(entry.previousStatus() != null) ? AssignmentStatus.valueOf(entry.previousStatus()) : null,
					AssignmentStatus.valueOf(entry.newStatus()), entry.occurredAt(), entry.actor().type(),
					(entry.actor().type() == ActorType.SYSTEM) ? null : entry.actor().id(), entry.source(),
					entry.reason()))
			.toList();
		Offer offer = row.offer();
		return new AssignmentView(row.id(), row.occurrenceId(), row.slotId(), AssignmentRole.valueOf(row.role()),
				row.providerId(), provider.reference(), provider.firstName(), AssignmentStatus.valueOf(row.status()),
				AssignmentMode.valueOf(row.mode()), row.createdBy(), row.createdAt(),
				(offer != null) ? offer.offeredAt() : null, (offer != null) ? offer.windowOpensAt() : null,
				(offer != null) ? offer.respondBy() : null, (offer != null) ? offer.smsRequested() : null, hold,
				responseView, payView, overrideView, row.replacesAssignmentId(),
				this.assignments.replacedBy(row.id()).orElse(null), endView, row.note(), entries, row.version());
	}

}
