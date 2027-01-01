package com.homeservice.api.assignment;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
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
 * time blocks, (5) the occurrence row ({@link AgreementService#lockForStaffing}, and its ASSIGNED
 * lock written and flushed there, {@link AgreementService#markAssigned}), and last (6) the
 * StatusHistory and the market's AuditLog. Every step that decides on the occurrence's status reads
 * it at (5), under that lock, and passes it to the table's guards; the reads before it are only a
 * pre-check. A deadlock or a lock wait that was given up anyway is answered as a concurrent change:
 * the caller reloads and retries.
 * <p>
 * The provider's blockers, flags and rank are recomputed on the server for every step that makes
 * or keeps an offer, whatever a UI showed. An override is needed for a provider with flags or who is
 * not RECOMMENDED, and later steps accept only the flags it covered. That assessment
 * ({@link CandidateSearch#assessForSlot}) runs before the step's transaction, under the search
 * admission limit, so a step never holds its connection and its locks while it runs; inside the
 * transaction, under the staffing record's and the provider's locks, the step checks again what
 * can have changed meanwhile, the provider's time ({@link CandidateSearch#timeBlockers}).
 * <p>
 * OPEN-QUESTION (assignment.yaml Q5; https://github.com/zekariass/home-service/pull/50): an
 * override on an enhanced-safeguarding service is maker-checker (P1.C1b-2). Until that is built,
 * this service refuses such an override (fail-closed); the safeguarding blockers
 * (MEET_AND_GREET_NOT_RECORDED, SAFEGUARDING_REQUIREMENT_NOT_MET, {@link SafeguardingGate}) are
 * never overridable in any case.
 */
@Service
public class AssignmentService {

	static final String CANDIDATE_HOLD_ACTION = "assignment.candidate-hold";

	static final String WINDOW_OPEN_ACTION = "assignment.offer-window-open";

	static final String RESPONSE_ACTION = "assignment.offer-response";

	static final String CREATE_OPERATION = "createAdminAssignment";

	static final String REPLACE_OPERATION = "replaceAdminAssignment";

	private static final String SOURCE = "admin";

	/** The StatusHistory source of the provider's own answers, in the provider app. */
	private static final String PROVIDER_SOURCE = "provider-app";

	private static final String TIMER_SOURCE = "timer";

	private static final Set<AgreementStatus> ASSIGNABLE_AGREEMENTS = Set.of(AgreementStatus.ACTIVE,
			AgreementStatus.TRIAL, AgreementStatus.NOTICE_PERIOD);

	private static final Set<OccurrenceStatus> LEAD_STATUSES = Set.of(OccurrenceStatus.SCHEDULED,
			OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceStatus.EN_ROUTE);

	private static final Set<OccurrenceStatus> HELPER_STATUSES = Set.of(OccurrenceStatus.SCHEDULED,
			OccurrenceStatus.PROVIDER_CONFIRMED, OccurrenceStatus.EN_ROUTE, OccurrenceStatus.ARRIVED,
			OccurrenceStatus.IN_PROGRESS);

	/** The blockers of the provider's time, which a step checks again under the provider's lock. */
	private static final Set<CandidateBlockerCode> TIME_BLOCKERS = EnumSet.of(CandidateBlockerCode.TIME_CONFLICT,
			CandidateBlockerCode.WORK_LIMIT, CandidateBlockerCode.ALREADY_ON_OCCURRENCE);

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

	private final LeadStatus lead;

	private final TransactionTemplate transaction;

	private final TransactionTemplate readOnly;

	AssignmentService(StaffingQueries staffing, AssignmentQueries assignments, TimeBlockQueries blocks, ProviderTime time,
			CandidateSearch search, AgreementService agreements, ProviderDirectory providers, MarketSettings markets,
			AssignmentPay pay, AutomaticRunCoverage automaticRuns, AssignmentIdempotency idempotency, Timers timers,
			StatusHistory history, AuditLog audit, ApplicationEventPublisher events, LeadStatus lead,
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
		this.lead = lead;
		this.transaction = new TransactionTemplate(transactionManager);
		this.readOnly = new TransactionTemplate(transactionManager);
		this.readOnly.setReadOnly(true);
	}

	/**
	 * Assigns a provider to a team slot ({@code createAdminAssignment}). A retry with the same
	 * Idempotency-Key and the same request answers as the first request did: the assignment it
	 * created, as it is now, or its final refusal again ({@link AssignmentIdempotency}).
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
	 * @throws IdempotentRefusalReplayException if the first request with the key was refused
	 * @throws CandidateSearchBusyException when the search admission limit has no turn for the
	 * provider's assessment
	 */
	public AssignmentView create(NewAssignment input, UUID staffUserId, String idempotencyKey, String path) {
		AssignmentIdempotency.Start start = this.idempotency.start(new AssignmentIdempotency.Request(staffUserId,
				CREATE_OPERATION, idempotencyKey, "POST", path, fingerprinted(input)));
		if (start instanceof Replay replay) {
			IdempotentRefusalReplayException refusal = replay.refusal();
			if (refusal != null) {
				throw refusal;
			}
			return get(Objects.requireNonNull(replay.assignmentId()));
		}
		Run run = (Run) start;
		UUID created;
		try {
			Prepared prepared = prepare(input, staffUserId, null);
			created = concurrent(
					() -> this.transaction.execute(status -> createIn(input, staffUserId, prepared, run, null)));
		}
		catch (RuntimeException ex) {
			this.idempotency.settle(run, ex);
			throw ex;
		}
		return get(created);
	}

	/**
	 * Offers or assigns a replacement for an ACCEPTED provider ({@code replaceAdminAssignment}): a new
	 * assignment of another provider to the same slot, linked by {@code replacesAssignmentId}, while the
	 * accepted one keeps the slot until the replacement is accepted; then the accepted one is RELEASED
	 * (REPLACED) first and the replacement ACCEPTED, in one transaction. The modes, checks, override
	 * rules, pay and conflicts are those of {@link #create}; {@code lockVersion} is the accepted
	 * assignment's.
	 * @throws AssignmentNotFoundException if the market has no such assignment
	 * @throws AssignmentStateConflictException if it is not ACCEPTED, or its slot already has a pending
	 * assignment, or the occurrence does not allow it
	 */
	public AssignmentView replace(UUID replacedId, NewReplacement input, UUID staffUserId, String idempotencyKey,
			String path) {
		AssignmentRow replaced = Objects.requireNonNull(this.readOnly.execute(status -> row(replacedId)));
		NewAssignment asked = input.toAssignment(replaced.occurrenceId(), replaced.slotId());
		AssignmentIdempotency.Start start = this.idempotency.start(new AssignmentIdempotency.Request(staffUserId,
				REPLACE_OPERATION, idempotencyKey, "POST", path, fingerprinted(asked)));
		if (start instanceof Replay replay) {
			IdempotentRefusalReplayException refusal = replay.refusal();
			if (refusal != null) {
				throw refusal;
			}
			return get(Objects.requireNonNull(replay.assignmentId()));
		}
		Run run = (Run) start;
		UUID created;
		try {
			Prepared prepared = prepare(asked, staffUserId, replacedId);
			created = concurrent(() -> this.transaction
				.execute(status -> createIn(asked, staffUserId, prepared, run, replacedId)));
		}
		catch (RuntimeException ex) {
			this.idempotency.settle(run, ex);
			throw ex;
		}
		return get(created);
	}

	/** The fields of a create its Idempotency-Key's fingerprint covers, in a fixed order. */
	private static List<@Nullable String> fingerprinted(NewAssignment input) {
		NewAssignment.OverrideInput override = input.override();
		NewAssignment.RecordedAcceptance response = input.response();
		List<@Nullable String> fields = new ArrayList<>();
		fields.add(input.occurrenceId().toString());
		fields.add(Long.toString(input.lockVersion()));
		fields.add(input.slotId().toString());
		fields.add(input.providerId().toString());
		fields.add(input.mode().name());
		fields.add((override != null) ? override.reasonCode().name() : null);
		fields.add((override != null) ? override.note() : null);
		fields.add(input.note());
		fields.add(Boolean.toString(input.alsoSms()));
		fields.add((response != null) ? response.channel().name() : null);
		fields.add((response != null) ? response.respondedAt().toString() : null);
		return fields;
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
		SlotAssessment assessment = assessBefore(assignmentId, staffUserId, row -> {
			requireVersion(row.version(), lockVersion, "Assignment " + assignmentId);
			if (AssignmentStatus.valueOf(row.status()) != AssignmentStatus.CANDIDATE_IDENTIFIED) {
				throw new AssignmentStateConflictException();
			}
		});
		return step(assignmentId, () -> offerIn(assignmentId, lockVersion, alsoSms, staffUserId, assessment));
	}

	/** Records the provider's answer given outside the app ({@code recordAdminAssignmentResponse}). */
	public AssignmentView recordResponse(UUID assignmentId, AssignmentAnswer answer, UUID staffUserId) {
		SlotAssessment assessment = null;
		if (answer.response() == RecordedResponse.ACCEPTED) {
			assessment = assessBefore(assignmentId, staffUserId, row -> {
				requireVersion(row.version(), answer.lockVersion(), "Assignment " + assignmentId);
				requireAnswerTime(row, answer, this.time.now());
				if (!AssignmentStatus.valueOf(row.status()).pending()) {
					throw new AssignmentStateConflictException();
				}
			});
		}
		SlotAssessment assessed = assessment;
		return step(assignmentId, () -> respondIn(assignmentId, answer, staffUserId, assessed));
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
		if (holdActive(row, this.time.now())) {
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

	/** What a create read and assessed before its transaction. */
	private record Prepared(OccurrenceView occurrence, SlotAssessment assessment) {

	}

	/**
	 * The create's checks on what it read without locks, in the order its transaction makes them,
	 * then the provider's assessment, before the transaction and outside it (S1: a create holds no
	 * connection and no lock while the assessment runs). The transaction checks again under its
	 * locks.
	 */
	private Prepared prepare(NewAssignment input, UUID staffUserId, @Nullable UUID replacedId) {
		UUID occurrenceId = input.occurrenceId();
		OccurrenceView occurrence = Objects.requireNonNull(this.readOnly.execute(status -> {
			Instant now = this.time.now();
			OccurrenceView seen = this.agreements.occurrence(occurrenceId);
			Optional<RecordRow> record = this.staffing.find(occurrenceId);
			if (record.isEmpty() && !seen.status().isOpen()) {
				throw new StaffingNotFoundException(occurrenceId);
			}
			if (replacedId != null) {
				requireReplaceable(row(replacedId), input.lockVersion());
			}
			else {
				requireVersion(record.map(RecordRow::version).orElse(0L), input.lockVersion(),
						"Staffing record " + occurrenceId);
			}
			this.automaticRuns.requireNone(occurrenceId, input.slotId());
			SlotRow slot = record.isPresent() ? slot(input)
					: defaultSlot(input).orElseThrow(() -> unknownSlot());
			requireSlotFree(seen, slot, now, replacedId);
			requireAgreementActive(seen);
			if (this.providers.find(input.providerId()).isEmpty()) {
				throw new ProviderNotFoundException(input.providerId());
			}
			return seen;
		}));
		SlotAssessment assessment = this.search.assessForSlot(new OccurrenceTarget(occurrenceId, input.slotId()),
				input.providerId(), staffUserId, null);
		requireAssignable(assessment);
		override(assessment, input.override(), staffUserId, this.time.now());
		return new Prepared(occurrence, assessment);
	}

	private UUID createIn(NewAssignment input, UUID staffUserId, Prepared prepared, Run run,
			@Nullable UUID replacedId) {
		Instant now = this.time.now();
		UUID occurrenceId = input.occurrenceId();
		OccurrenceView seen = prepared.occurrence();
		AssignmentRow replaced = null;
		if (replacedId != null) {
			// Lock-order steps 1 and 2: the staffing record, then the accepted assignment replaced.
			lockRecord(occurrenceId);
			replaced = lockRow(replacedId);
			requireReplaceable(replaced, input.lockVersion());
		}
		else {
			RecordRow record = lockOrCreateRecord(seen, input.lockVersion(), now);
			requireVersion(record.version(), input.lockVersion(), "Staffing record " + occurrenceId);
		}
		this.automaticRuns.requireNone(occurrenceId, input.slotId());
		SlotRow slot = slot(input);
		AssignmentRole role = AssignmentRole.valueOf(slot.role());
		requireSlotFree(seen, slot, now, replacedId);
		requireAgreementActive(seen);

		UUID assignmentId = UuidV7.next();
		// A recorded acceptance of a replacement also ends the replaced provider's commitment.
		AssignmentRow replacedNow = (replaced != null && input.mode() == AssignmentMode.RECORD_ACCEPTANCE) ? replaced
				: null;
		lockProviders(input.providerId(), (replacedNow != null) ? replacedNow.providerId() : null);
		SlotAssessment assessment = withTimeNow(prepared.assessment(), input.providerId(), seen, null);
		requireAssignable(assessment);
		Override override = override(assessment, input.override(), staffUserId, now);
		AssignmentProperties.Market settings = this.markets.current().settings();
		AssignmentProperties.Offers offers = settings.offers();
		AgreedServiceView agreed = this.agreements.agreedService(seen.agreementId()).orElseThrow();
		String skill = skill(slot, assessment);
		AssignmentPay.Evaluated evaluated = this.pay.evaluate(offers.payBookKey(), assignmentId, occurrenceId,
				agreed.serviceCode() + "." + agreed.variantCode(), skill, level(skill, assessment), seen.startsAt(),
				seen.endsAt(), seen.timeZone(), now);

		OfferTiming timing = null;
		if (input.mode() == AssignmentMode.OFFER) {
			timing = OfferTiming.at(now, seen.startsAt(), seen.timeZone(), offers);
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
				ProviderHoldOwnerType.ASSIGNMENT.name(), assignmentId, null, seen.startsAt(), seen.endsAt(),
				settings.travelBufferMinutes(), ProviderHoldStatus.ACTIVE.name(), holdExpires), SOURCE);
		boolean held = holdActive(hold, now);
		UUID commitmentId = null;
		if (input.mode() == AssignmentMode.RECORD_ACCEPTANCE) {
			this.time.end(hold, HoldEvent.CONVERT, null, SOURCE);
			commitmentId = this.time.commit(input.providerId(), assignmentId, seen.startsAt(), seen.endsAt(),
					hold.bufferMinutes()).id();
			if (replacedNow != null && replacedNow.commitmentId() != null) {
				this.blocks.endCommitment(replacedNow.commitmentId(), AssignmentEndReason.REPLACED.name(), now);
			}
		}

		// Lock-order step 5: the occurrence's status, under its lock, decides.
		OccurrenceView occurrence = lockOccurrence(seen);
		boolean allows = occurrenceAllows(occurrence, role, now);
		Actor staff = Actor.staff(staffUserId.toString());
		AssignmentStatus status = AssignmentStatus.CANDIDATE_IDENTIFIED;
		TransitionResult<AssignmentStatus, AssignmentEvent> result = null;
		Offer offer = null;
		Response response = null;
		switch (input.mode()) {
			case IDENTIFY_CANDIDATE -> {
				// No transition, so no guard: the occurrence's status is checked here.
				if (!allows) {
					throw new AssignmentStateConflictException();
				}
			}
			case OFFER -> {
				OfferTiming offered = Objects.requireNonNull(timing);
				result = apply(status, offered.quiet() ? AssignmentEvent.OFFER_DEFERRED : AssignmentEvent.OFFER, staff,
						new AssignmentLifecycle.Context(held, approvalSettled(override), offered.quiet(), true, allows));
				offer = new Offer(now, offered.windowOpensAt(), offered.respondBy(), input.alsoSms());
			}
			case RECORD_ACCEPTANCE -> {
				NewAssignment.RecordedAcceptance answer = Objects.requireNonNull(accepted);
				result = apply(status, AssignmentEvent.RECORD_ACCEPTANCE, staff, new AssignmentLifecycle.Context(held,
						approvalSettled(override), false, beforeRespondBy(staff, null, now), allows));
				response = new Response(RecordedResponse.ACCEPTED.name(), answer.channel().name(),
						answer.respondedAt(), now, staffUserId, null, null);
			}
		}
		if (result != null) {
			status = result.to();
		}
		Integer distanceKm = (assessment.distanceMeters() != null)
				? (int) Math.ceil(assessment.distanceMeters() / 1000.0) : null;
		if (replacedNow != null) {
			// RELEASED first, so the slot never has two ACCEPTED assignments.
			releaseReplaced(replacedNow, SOURCE, now);
		}
		AssignmentRow row = new AssignmentRow(assignmentId, occurrenceId, slot.id(), input.providerId(), role.name(),
				status.name(), input.mode().name(), staffUserId, offer, hold.id(), commitmentId, response,
				evaluated.pay(), override, replacedId, distanceKm, null, input.note(), 0, now);
		try {
			this.assignments.insert(row, evaluated.lines(), now);
		}
		catch (SlotTakenException ex) {
			// Defence in depth: under the staffing record's lock requireSlotFree has already refused a
			// taken slot; the unique index is the backstop for a path that would not take that lock.
			throw new AssignmentStateConflictException();
		}
		if (status == AssignmentStatus.ACCEPTED) {
			this.agreements.markAssigned(occurrenceId, true);
			this.lead.changed(occurrence, role, staff, SOURCE, null);
		}
		this.idempotency.complete(run, 201, assignmentId);
		scheduleTimers(row, hold);
		this.staffing.touch(occurrenceId, now);
		UUID marketId = MarketScope.require();
		this.history.recordTransition(StatusChange.created(AssignmentLifecycle.RECORD_TYPE, assignmentId, marketId,
				AssignmentStatus.CANDIDATE_IDENTIFIED, input.mode().name(), staff, SOURCE, null, now));
		if (result != null) {
			this.history.recordTransition(AssignmentLifecycle.RECORD_TYPE, assignmentId, marketId, result, SOURCE, null,
					now);
		}
		Map<String, Object> details = details(row);
		details.put("mode", input.mode().name());
		if (replacedId != null) {
			details.put("replacesAssignmentId", replacedId.toString());
		}
		appendAudit(staff, (replacedId != null) ? "assignment.replace" : "assignment.create", row, details);
		this.events.publishEvent(new AssignmentStatusChanged(UuidV7.next(), marketId, assignmentId, occurrenceId,
				slot.id(), input.providerId(), role, null, status, offer != null && offer.smsRequested()));
		if (status == AssignmentStatus.ACCEPTED) {
			teamChanged(occurrenceId);
		}
		return assignmentId;
	}

	/** The create's slot: a current slot of the occurrence's stored record. */
	private SlotRow slot(NewAssignment input) {
		return this.staffing.slot(input.slotId())
			.filter(found -> found.occurrenceId().equals(input.occurrenceId()) && found.removedAt() == null)
			.orElseThrow(AssignmentService::unknownSlot);
	}

	/** Without a stored record, the occurrence has only its default LEAD slot, whose ID is its own. */
	private Optional<SlotRow> defaultSlot(NewAssignment input) {
		if (!input.slotId().equals(input.occurrenceId())) {
			return Optional.empty();
		}
		return Optional.of(new SlotRow(input.occurrenceId(), input.occurrenceId(), AssignmentRole.LEAD.name(), null, 0,
				null, this.time.now()));
	}

	private static InvalidAssignmentInputException unknownSlot() {
		return new InvalidAssignmentInputException("The occurrence has no such slot.", "/slotId", "unknown_slot");
	}

	/**
	 * The slot's role may be staffed on the occurrence as read, and no live assignment holds the slot,
	 * except, for a replacement, the ACCEPTED one it replaces (a pending one refuses it either way).
	 */
	private void requireSlotFree(OccurrenceView occurrence, SlotRow slot, Instant now, @Nullable UUID replacedId) {
		if (!occurrenceAllows(occurrence, AssignmentRole.valueOf(slot.role()), now)) {
			throw new AssignmentStateConflictException();
		}
		boolean taken = this.assignments.forOccurrence(occurrence.id())
			.stream()
			.anyMatch(other -> other.slotId().equals(slot.id()) && !other.id().equals(replacedId)
					&& AssignmentStatus.valueOf(other.status()).holdsSlot());
		if (taken) {
			throw new AssignmentStateConflictException();
		}
	}

	/** The assignment a replacement replaces: at the version the caller read, and still ACCEPTED. */
	private static void requireReplaceable(AssignmentRow replaced, long lockVersion) {
		requireVersion(replaced.version(), lockVersion, "Assignment " + replaced.id());
		if (AssignmentStatus.valueOf(replaced.status()) != AssignmentStatus.ACCEPTED) {
			throw new AssignmentStateConflictException();
		}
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

	/**
	 * Before a step that makes or keeps an offer, and outside its transaction: the step's own checks
	 * on the assignment as read without locks, the occurrence's status for its role, and then the
	 * provider's assessment, which the transaction judges under its locks ({@link #recheck}).
	 */
	private SlotAssessment assessBefore(UUID assignmentId, UUID staffUserId, Consumer<AssignmentRow> checks) {
		AssignmentRow row = Objects.requireNonNull(this.readOnly.execute(status -> {
			AssignmentRow found = row(assignmentId);
			checks.accept(found);
			OccurrenceView occurrence = this.agreements.occurrence(found.occurrenceId());
			if (!occurrenceAllows(occurrence, AssignmentRole.valueOf(found.role()), this.time.now())) {
				throw new AssignmentStateConflictException();
			}
			return found;
		}));
		return this.search.assessForSlot(new OccurrenceTarget(row.occurrenceId(), row.slotId()), row.providerId(),
				staffUserId, row.id());
	}

	private Outcome offerIn(UUID assignmentId, long lockVersion, boolean alsoSms, UUID staffUserId,
			SlotAssessment assessment) {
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
		this.time.lock(row.providerId());
		boolean held = holdActive(row, now);
		if (!held) {
			end(row, AssignmentEvent.LAPSE, ProviderTime.SYSTEM, AssignmentEndReason.CANDIDATE_HOLD_LAPSED, null, null,
					null, SOURCE);
			return new Lapsed();
		}
		requireAgreementActive(occurrence);
		recheck(row, assessment, occurrence);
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
		boolean allows = occurrenceAllows(lockOccurrence(occurrence), role, now);
		AssignmentRow updated = change(row.withOffer(new Offer(now, timing.windowOpensAt(), timing.respondBy(), alsoSms)),
				timing.quiet() ? AssignmentEvent.OFFER_DEFERRED : AssignmentEvent.OFFER, staff,
				new AssignmentLifecycle.Context(held, approvalSettled(row.override()), timing.quiet(), true, allows),
				SOURCE, null);
		scheduleTimers(updated, hold);
		appendAudit(staff, "assignment.offer", updated, details(updated));
		return new Done();
	}

	private Outcome respondIn(UUID assignmentId, AssignmentAnswer answer, UUID staffUserId,
			@Nullable SlotAssessment assessment) {
		AssignmentRow seen = row(assignmentId);
		cancelTimers(assignmentId);
		lockRecord(seen.occurrenceId());
		Locked locked = lockWithReplaced(seen);
		AssignmentRow row = locked.row();
		requireVersion(row.version(), answer.lockVersion(), "Assignment " + assignmentId);
		Instant now = this.time.now();
		requireAnswerTime(row, answer, now);
		AssignmentStatus status = AssignmentStatus.valueOf(row.status());
		Actor staff = Actor.staff(staffUserId.toString());
		Response response = new Response(answer.response().name(), answer.channel().name(), answer.respondedAt(), now,
				staffUserId, (answer.declineReasonCode() != null) ? answer.declineReasonCode().name() : null, null);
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
		AssignmentRow updated = accept(locked, answered, staff, Objects.requireNonNull(assessment), SOURCE);
		if (updated == null) {
			return new Lapsed();
		}
		appendAudit(staff, "assignment.record-response", updated, details(updated));
		return new Done();
	}

	/**
	 * Accepts a pending assignment, as staff record it or the provider answers in the app, after its
	 * staffing record and assignment rows are locked (lock-order steps 1 and 2). A replacement whose
	 * replaced provider is still ACCEPTED releases them first (REPLACED), in this transaction; one
	 * whose replaced provider was released or withdrew meanwhile is a plain acceptance.
	 * @return the accepted assignment, or null when its hold had ended: it then lapsed or expired, in
	 * this transaction, which the caller commits before refusing the step
	 */
	private @Nullable AssignmentRow accept(Locked locked, AssignmentRow answered, Actor actor,
			SlotAssessment assessment, String source) {
		AssignmentRow row = locked.row();
		AssignmentStatus status = AssignmentStatus.valueOf(row.status());
		AssignmentRow replaced = locked.replaced();
		AssignmentRow replacing = (replaced != null
				&& AssignmentStatus.valueOf(replaced.status()) == AssignmentStatus.ACCEPTED) ? replaced : null;
		Instant now = this.time.now();
		OccurrenceView occurrence = this.agreements.occurrence(row.occurrenceId());
		AssignmentRole role = AssignmentRole.valueOf(row.role());
		lockProviders(row.providerId(), (replacing != null) ? replacing.providerId() : null);
		boolean held = holdActive(row, now);
		if (!held) {
			end(row, (status == AssignmentStatus.CANDIDATE_IDENTIFIED) ? AssignmentEvent.LAPSE : AssignmentEvent.EXPIRE,
					ProviderTime.SYSTEM,
					(status == AssignmentStatus.CANDIDATE_IDENTIFIED) ? AssignmentEndReason.CANDIDATE_HOLD_LAPSED
							: AssignmentEndReason.RESPONSE_WINDOW_PASSED,
					null, null, null, source);
			return null;
		}
		requireAgreementActive(occurrence);
		recheck(row, assessment, occurrence);
		BlockRow hold = this.blocks.find(Objects.requireNonNull(row.holdId())).orElseThrow();
		this.time.end(hold, HoldEvent.CONVERT, null, source);
		UUID commitmentId = this.time.commit(row.providerId(), row.id(), occurrence.startsAt(), occurrence.endsAt(),
				hold.bufferMinutes()).id();
		if (replacing != null && replacing.commitmentId() != null) {
			this.blocks.endCommitment(replacing.commitmentId(), AssignmentEndReason.REPLACED.name(), now);
		}
		// Lock-order step 5: the occurrence's status, under its lock, decides, and its ASSIGNED lock is
		// written there, before the history and the AuditLog.
		OccurrenceView underLock = lockOccurrence(occurrence);
		boolean allows = occurrenceAllows(underLock, role, now);
		AssignmentLifecycle.Context context = new AssignmentLifecycle.Context(held, approvalSettled(row.override()),
				false, beforeRespondBy(actor, row.offer(), now), allows);
		AssignmentEvent event = (status == AssignmentStatus.CANDIDATE_IDENTIFIED) ? AssignmentEvent.RECORD_ACCEPTANCE
				: AssignmentEvent.ACCEPT;
		apply(status, event, actor, context);
		if (replacing != null) {
			// RELEASED first, so the slot never has two ACCEPTED assignments.
			releaseReplaced(replacing, source, now);
		}
		this.agreements.markAssigned(row.occurrenceId(), true);
		AssignmentRow updated = change(answered.withCommitment(commitmentId), event, actor, context, source, null);
		this.lead.changed(underLock, role, actor, source, null);
		teamChanged(row.occurrenceId());
		return updated;
	}

	/** Ends a replaced provider's ACCEPTED assignment (REPLACED); the caller already ended its commitment. */
	private void releaseReplaced(AssignmentRow replaced, String source, Instant now) {
		change(replaced.withEnd(new End(now, AssignmentEndReason.REPLACED.name(), null, null, null)),
				AssignmentEvent.REPLACED, ProviderTime.SYSTEM, AssignmentLifecycle.Context.NONE, source,
				AssignmentEndReason.REPLACED.name());
	}

	// ---- The provider's own answers (provider app; ProviderJobService), each in one transaction ----

	/**
	 * The provider accepts their open offer ({@code acceptMyJobOffer}): the checks on the offer as
	 * read, then the provider's assessment before the transaction, then the acceptance under the locks.
	 * The success's Idempotency-Key outcome is recorded in the acceptance's transaction.
	 * @throws AssignmentNotFoundException if it is not an offer made to this provider
	 * @throws AssignmentStateConflictException if the offer is no longer open or answerable, or its hold
	 * ended (it then expired, in a transaction that committed)
	 */
	void acceptByProvider(UUID assignmentId, UUID providerId, UUID accountId, @Nullable Instant deviceRecordedAt,
			Run run) {
		AssignmentRow seen = Objects.requireNonNull(this.readOnly.execute(status -> {
			AssignmentRow found = ownOffer(assignmentId, providerId);
			requireAnswerable(found, this.time.now());
			OccurrenceView occurrence = this.agreements.occurrence(found.occurrenceId());
			if (!occurrenceAllows(occurrence, AssignmentRole.valueOf(found.role()), this.time.now())) {
				throw new AssignmentStateConflictException();
			}
			return found;
		}));
		SlotAssessment assessment = this.search.assessForSlot(new OccurrenceTarget(seen.occurrenceId(), seen.slotId()),
				providerId, accountId, seen.id());
		Outcome outcome = concurrent(() -> this.transaction.execute(status -> {
			cancelTimers(assignmentId);
			lockRecord(seen.occurrenceId());
			Locked locked = lockWithReplaced(seen);
			AssignmentRow row = locked.row();
			requireOwnOffer(row, providerId);
			Instant now = this.time.now();
			if (!AssignmentStatus.valueOf(row.status()).open()) {
				throw new AssignmentStateConflictException();
			}
			Response response = new Response(RecordedResponse.ACCEPTED.name(), ResponseChannel.APP.name(), now, now, null,
					null, deviceRecordedAt);
			AssignmentRow updated = accept(locked, row.withResponse(response), provider(accountId), assessment,
					PROVIDER_SOURCE);
			if (updated == null) {
				return new Lapsed();
			}
			this.idempotency.complete(run, 200, assignmentId);
			return new Done();
		}));
		if (outcome instanceof Lapsed) {
			throw new AssignmentStateConflictException();
		}
	}

	/**
	 * The provider declines their open offer ({@code declineMyJobOffer}): DECLINED, its hold released.
	 * @throws AssignmentNotFoundException if it is not an offer made to this provider
	 * @throws AssignmentStateConflictException if the offer is no longer open, or {@code respondBy} passed
	 */
	void declineByProvider(UUID assignmentId, UUID providerId, UUID accountId,
			@Nullable JobDeclineReasonCode reasonCode, @Nullable Instant deviceRecordedAt, Run run) {
		concurrent(() -> this.transaction.execute(status -> {
			AssignmentRow seen = ownOffer(assignmentId, providerId);
			cancelTimers(assignmentId);
			lockRecord(seen.occurrenceId());
			AssignmentRow row = lockRow(assignmentId);
			requireOwnOffer(row, providerId);
			Instant now = this.time.now();
			requireAnswerable(row, now);
			this.time.lock(providerId);
			Response response = new Response(RecordedResponse.DECLINED.name(), ResponseChannel.APP.name(), now, now, null,
					(reasonCode != null) ? reasonCode.name() : null, deviceRecordedAt);
			end(row.withResponse(response), AssignmentEvent.DECLINE, provider(accountId),
					AssignmentEndReason.PROVIDER_DECLINED, null, null, null, PROVIDER_SOURCE);
			this.idempotency.complete(run, 200, assignmentId);
			return new Done();
		}));
	}

	/**
	 * The provider withdraws from an accepted job ({@code withdrawFromMyJob}): RELEASED with reason
	 * PROVIDER_WITHDREW, only while the occurrence is SCHEDULED or PROVIDER_CONFIRMED and before
	 * {@code startsAt} (the table's {@code withdrawable} guard, decided under the occurrence's lock).
	 * For the LEAD the occurrence goes back to SCHEDULED (release-lead). Within
	 * {@code lateWithdrawalHoursBefore} of the start it is a late withdrawal: flagged, counted in the
	 * provider's reliability record, and escalated at once. A pending replacement of it stays the
	 * slot's pending offer. The transition is applied from the status read under the row's lock, so
	 * one that changed after the unlocked read is refused.
	 * @throws AssignmentNotFoundException if it is not this provider's ACCEPTED assignment, as read under
	 * its lock
	 * @throws AssignmentStateConflictException if it is too late to withdraw in the app
	 */
	void withdrawByProvider(UUID assignmentId, UUID providerId, UUID accountId, JobWithdrawalReasonCode reasonCode,
			Run run) {
		concurrent(() -> this.transaction.execute(status -> {
			AssignmentRow seen = ownJob(assignmentId, providerId);
			lockRecord(seen.occurrenceId());
			AssignmentRow row = lockRow(assignmentId);
			if (!row.providerId().equals(providerId)
					|| AssignmentStatus.valueOf(row.status()) != AssignmentStatus.ACCEPTED) {
				throw new AssignmentNotFoundException(assignmentId);
			}
			Instant now = this.time.now();
			this.time.lock(providerId);
			if (row.commitmentId() != null) {
				this.blocks.endCommitment(row.commitmentId(), AssignmentEndReason.PROVIDER_WITHDREW.name(), now);
			}
			// Lock-order step 5: the occurrence's status, under its lock, decides.
			OccurrenceView occurrence = this.agreements.lockForStaffing(row.occurrenceId());
			Actor provider = provider(accountId);
			AssignmentLifecycle.Context context = new AssignmentLifecycle.Context(false, approvalSettled(row.override()),
					false, true, withdrawable(occurrence, now));
			apply(AssignmentStatus.valueOf(row.status()), AssignmentEvent.WITHDRAW, provider, context);
			boolean stillAssigned = this.assignments.forOccurrence(row.occurrenceId())
				.stream()
				.anyMatch(other -> !other.id().equals(row.id())
						&& other.status().equals(AssignmentStatus.ACCEPTED.name()));
			if (!stillAssigned) {
				this.agreements.markAssigned(row.occurrenceId(), false);
			}
			boolean late = lateWithdrawal(occurrence, now);
			change(row.withEnd(
					new End(now, AssignmentEndReason.PROVIDER_WITHDREW.name(), null, reasonCode.name(), null, late)),
					AssignmentEvent.WITHDRAW, provider, context, PROVIDER_SOURCE, reasonCode.name());
			this.lead.changed(occurrence, AssignmentRole.valueOf(row.role()), provider, PROVIDER_SOURCE,
					AssignmentEndReason.PROVIDER_WITHDREW.name());
			if (late) {
				withdrewLate(row, now);
			}
			this.idempotency.complete(run, 204, assignmentId);
			teamChanged(row.occurrenceId());
			return new Done();
		}));
	}

	/**
	 * Whether a provider may still withdraw in the app (PROVIDER WITHDRAWAL): the occurrence is
	 * SCHEDULED or PROVIDER_CONFIRMED, and its start has not passed. Later, they call operations.
	 */
	static boolean withdrawable(OccurrenceView occurrence, Instant now) {
		return (occurrence.status() == OccurrenceStatus.SCHEDULED
				|| occurrence.status() == OccurrenceStatus.PROVIDER_CONFIRMED) && now.isBefore(occurrence.startsAt());
	}

	/**
	 * Whether a withdrawal now is late (PROVIDER WITHDRAWAL; decided, register C0-C Q13): at or after
	 * {@code startsAt} minus the market's {@code lateWithdrawalHoursBefore} (ILLUSTRATIVE).
	 */
	private boolean lateWithdrawal(OccurrenceView occurrence, Instant now) {
		Duration before = this.markets.current().settings().jobs().lateWithdrawalBefore();
		return !now.isBefore(occurrence.startsAt().minus(before));
	}

	/**
	 * A late withdrawal, under the staffing record's lock: the record is escalated at once, and the
	 * escalation and the provider's reliability record are published.
	 */
	private void withdrewLate(AssignmentRow row, Instant now) {
		this.staffing.escalate(row.occurrenceId(), now);
		UUID marketId = MarketScope.require();
		this.events.publishEvent(
				new ProviderWithdrewLate(UuidV7.next(), marketId, row.providerId(), row.id(), row.occurrenceId()));
		this.events.publishEvent(new OccurrenceStaffingEscalated(UuidV7.next(), marketId, row.occurrenceId()));
	}

	/** An offer the app showed this provider; anything else is answered as not found (404). */
	private AssignmentRow ownOffer(UUID assignmentId, UUID providerId) {
		AssignmentRow row = row(assignmentId);
		requireOwnOffer(row, providerId);
		return row;
	}

	private static void requireOwnOffer(AssignmentRow row, UUID providerId) {
		if (!row.providerId().equals(providerId) || row.offer() == null) {
			throw new AssignmentNotFoundException(row.id());
		}
	}

	/** This provider's ACCEPTED assignment; anything else is answered as not found (404). */
	private AssignmentRow ownJob(UUID assignmentId, UUID providerId) {
		AssignmentRow row = row(assignmentId);
		if (!row.providerId().equals(providerId)
				|| AssignmentStatus.valueOf(row.status()) != AssignmentStatus.ACCEPTED) {
			throw new AssignmentNotFoundException(assignmentId);
		}
		return row;
	}

	/** An offer the provider can still answer: OFFERED or AWAITING_RESPONSE, before {@code respondBy}. */
	private static void requireAnswerable(AssignmentRow row, Instant now) {
		Offer offer = Objects.requireNonNull(row.offer());
		if (!AssignmentStatus.valueOf(row.status()).open() || !now.isBefore(offer.respondBy())) {
			throw new AssignmentStateConflictException();
		}
	}

	private static Actor provider(UUID accountId) {
		return Actor.provider(accountId.toString());
	}

	/** An assignment, and the one it replaces if any, locked together (lock-order step 2). */
	private record Locked(AssignmentRow row, @Nullable AssignmentRow replaced) {

	}

	/** Locks the assignment and the one it replaces, in ascending ID order (lock-order step 2). */
	private Locked lockWithReplaced(AssignmentRow seen) {
		UUID replacedId = seen.replacesAssignmentId();
		if (replacedId == null) {
			return new Locked(lockRow(seen.id()), null);
		}
		if (ascending(replacedId, seen.id())) {
			AssignmentRow replaced = lockRow(replacedId);
			return new Locked(lockRow(seen.id()), replaced);
		}
		AssignmentRow row = lockRow(seen.id());
		return new Locked(row, lockRow(replacedId));
	}

	/** Takes the providers' work locks in ascending provider ID order (lock-order step 3). */
	private void lockProviders(UUID providerId, @Nullable UUID otherProviderId) {
		if (otherProviderId == null || otherProviderId.equals(providerId)) {
			this.time.lock(providerId);
			return;
		}
		boolean first = ascending(providerId, otherProviderId);
		this.time.lock(first ? providerId : otherProviderId);
		this.time.lock(first ? otherProviderId : providerId);
	}

	/** Whether {@code a} sorts before {@code b} as PostgreSQL orders UUIDs (unsigned, byte by byte). */
	static boolean ascending(UUID a, UUID b) {
		int high = Long.compareUnsigned(a.getMostSignificantBits(), b.getMostSignificantBits());
		return (high != 0) ? high < 0
				: Long.compareUnsigned(a.getLeastSignificantBits(), b.getLeastSignificantBits()) < 0;
	}

	/**
	 * A recorded answer's time: not in the future, and not before the offer it answers
	 * (assignment.yaml AdminAssignmentResponse {@code respondedAt}).
	 */
	private static void requireAnswerTime(AssignmentRow row, AssignmentAnswer answer, Instant now) {
		if (answer.respondedAt().isAfter(now)) {
			throw new InvalidAssignmentInputException("The time is in the future.", "/respondedAt", "in_future");
		}
		Offer offer = row.offer();
		if (offer != null && answer.respondedAt().isBefore(offer.offeredAt())) {
			throw new InvalidAssignmentInputException("The time is before the offer was sent.", "/respondedAt",
					"before_offer");
		}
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
		this.time.lock(row.providerId());
		if (row.commitmentId() != null) {
			this.blocks.endCommitment(row.commitmentId(), AssignmentEndReason.RELEASED_BY_STAFF.name(), now);
		}
		// Lock-order step 5: the occurrence's status, under its lock, decides whether the provider can
		// be released, and its ASSIGNED lock is cleared there once nobody else is ACCEPTED.
		OccurrenceView occurrence = this.agreements.lockForStaffing(row.occurrenceId());
		boolean allows = occurrenceAllows(occurrence, AssignmentRole.valueOf(row.role()), now);
		Actor staff = Actor.staff(staffUserId.toString());
		AssignmentLifecycle.Context context = new AssignmentLifecycle.Context(false, approvalSettled(row.override()),
				false, true, allows);
		apply(AssignmentStatus.ACCEPTED, AssignmentEvent.RELEASE, staff, context);
		boolean stillAssigned = this.assignments.forOccurrence(row.occurrenceId())
			.stream()
			.anyMatch(other -> !other.id().equals(row.id()) && other.status().equals(AssignmentStatus.ACCEPTED.name()));
		if (!stillAssigned) {
			this.agreements.markAssigned(row.occurrenceId(), false);
		}
		// The provider asked operations to release them: a withdrawal, late within the window (Q13).
		boolean late = ending.reasonCode() == StaffEndReasonCode.PROVIDER_CANNOT_ATTEND
				&& lateWithdrawal(occurrence, now);
		AssignmentRow updated = change(row.withNote(noteOf(row, ending.note()))
			.withEnd(new End(now, AssignmentEndReason.RELEASED_BY_STAFF.name(), ending.reasonCode().name(), null,
					staffUserId, late)),
				AssignmentEvent.RELEASE, staff, context, SOURCE, ending.reasonCode().name());
		this.lead.changed(occurrence, AssignmentRole.valueOf(row.role()), staff, SOURCE, ending.reasonCode().name());
		if (late) {
			withdrewLate(row, now);
		}
		appendAudit(staff, "assignment.release", updated, details(updated));
		teamChanged(row.occurrenceId());
		return new Done();
	}

	// ---- Shared steps ----

	/**
	 * Ends a pending assignment (DECLINED, EXPIRED or CANCELLED) through the table, releasing its hold
	 * first if it is still ACTIVE (lock-order step 4 before the history, step 6); the caller holds the
	 * provider's lock. These rows have no guard, so the context is {@link AssignmentLifecycle.Context#NONE}.
	 */
	private AssignmentRow end(AssignmentRow row, AssignmentEvent event, Actor actor, AssignmentEndReason reason,
			@Nullable StaffEndReasonCode staffReason, @Nullable UUID endedBy, @Nullable String withdrawal,
			String source) {
		Instant now = this.time.now();
		apply(AssignmentStatus.valueOf(row.status()), event, actor, AssignmentLifecycle.Context.NONE);
		if (row.holdId() != null) {
			Optional<BlockRow> hold = this.blocks.find(row.holdId());
			if (hold.isPresent() && hold.get().active()) {
				this.time.end(hold.get(), HoldEvent.RELEASE, reason.name(), source);
			}
		}
		return change(row.withEnd(new End(now, reason.name(), (staffReason != null) ? staffReason.name() : null,
				withdrawal, endedBy)), event, actor, AssignmentLifecycle.Context.NONE, source,
				(staffReason != null) ? staffReason.name() : reason.name());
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
			// Defence in depth, unreachable through this service: a create refuses a slot that has a
			// pending or an ACCEPTED assignment (requireSlotFree), so a slot never has both and an
			// acceptance cannot meet another ACCEPTED one; replacements, which can, come with P1.C1b-2.
			// The unique indexes stay the backstop.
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
	 * The blockers and flags again, for a later step, from the assessment made before its transaction
	 * with the provider's time checked again now, under the provider's lock: any blocker refuses it,
	 * and so does a flag the override did not cover (or any flag, without an override).
	 */
	private void recheck(AssignmentRow row, SlotAssessment before, OccurrenceView occurrence) {
		SlotAssessment assessment = withTimeNow(before, row.providerId(), occurrence, row.id());
		requireAssignable(assessment);
		List<String> covered = (row.override() != null) ? row.override().flags() : List.of();
		boolean uncovered = assessment.flags().stream().anyMatch(flag -> !covered.contains(flag.name()));
		if (uncovered) {
			throw new InvalidAssignmentInputException("The override does not cover the provider's flags now.",
					"/override", "override_not_covering");
		}
	}

	/**
	 * An assessment made before the step's transaction, with the blockers of the provider's time
	 * replaced by what they are now ({@link CandidateSearch#timeBlockers}) and the safeguarding
	 * clearance checked again ({@link CandidateSearch#safeguardingNow}). The caller holds the
	 * staffing record's and the provider's locks, so these stand until it commits.
	 */
	private SlotAssessment withTimeNow(SlotAssessment assessment, UUID providerId, OccurrenceView occurrence,
			@Nullable UUID ignoredAssignment) {
		if (!assessment.found()) {
			return assessment;
		}
		EnumSet<CandidateBlockerCode> blockers = EnumSet.noneOf(CandidateBlockerCode.class);
		assessment.blockers().stream().filter(blocker -> !TIME_BLOCKERS.contains(blocker)).forEach(blockers::add);
		blockers.addAll(this.search.timeBlockers(providerId, occurrence.id(), occurrence.startsAt(),
				occurrence.endsAt(), ignoredAssignment));
		// The safeguarding clearance again, after the locks: a meet-and-greet revoked (or a check
		// lapsed) since the assessment refuses the step (support.yaml Q9; fail-closed).
		CandidateBlockerCode safeguarding = this.search.safeguardingNow(assessment);
		if (safeguarding != null) {
			blockers.add(safeguarding);
		}
		return assessment.withBlockers(List.copyOf(blockers));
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
			// Defence in depth: a provider without a skill of the category is not found by the
			// assessment (requireAssignable refuses it first); kept so pay is never evaluated without one.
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

	/** The guards' {@code holdActive}: the assignment's hold is ACTIVE and before its {@code expiresAt}. */
	private boolean holdActive(AssignmentRow row, Instant now) {
		if (row.holdId() == null) {
			return false;
		}
		return this.blocks.find(row.holdId()).map(hold -> holdActive(hold, now)).orElse(false);
	}

	private static boolean holdActive(BlockRow hold, Instant now) {
		return hold.active() && ProviderHoldStatus.ACTIVE.name().equals(hold.holdStatus()) && hold.expiresAt() != null
				&& hold.expiresAt().isAfter(now);
	}

	/**
	 * The guards' {@code approvalSettled}: no override approval waits or was refused. An override that
	 * names an approval is never settled yet (fail-closed): maker-checker approvals, and reading their
	 * outcome, come with P1.C1b-2 (Q5).
	 */
	private static boolean approvalSettled(@Nullable Override override) {
		return override == null || override.approvalId() == null;
	}

	/**
	 * The guards' {@code beforeRespondBy}: {@code respondBy} has not passed, or there is no offer, or
	 * staff record an answer the provider gave them (assignment.yaml recordAdminAssignmentResponse: a
	 * staff-recorded answer is not refused for the window having passed; the hold still has to be
	 * ACTIVE).
	 */
	private static boolean beforeRespondBy(Actor actor, @Nullable Offer offer, Instant now) {
		return actor.type() == ActorType.STAFF || offer == null || now.isBefore(offer.respondBy());
	}

	/**
	 * Lock-order step 5: the occurrence under its lock, as it is now. A step that read it moved
	 * (another start or end) is refused as a concurrent change, since its hold and pay were for the
	 * times it read.
	 */
	private OccurrenceView lockOccurrence(OccurrenceView seen) {
		OccurrenceView locked = this.agreements.lockForStaffing(seen.id());
		if (!locked.startsAt().equals(seen.startsAt()) || !locked.endsAt().equals(seen.endsAt())) {
			throw new OptimisticLockingFailureException("Occurrence " + seen.id() + " moved meanwhile");
		}
		return locked;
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
								? JobDeclineReasonCode.valueOf(response.declineReasonCode()) : null,
						response.deviceRecordedAt())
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
						end.withdrawalReasonCode(), end.endedBy(), end.lateWithdrawal())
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
