package com.homeservice.api.scheduling.agreement;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.markets.BusinessCalendarService;
import com.homeservice.api.scheduling.agreement.ChangeRequestRefusedException.Reason;
import com.homeservice.api.scheduling.persistence.AgreementEntity;
import com.homeservice.api.scheduling.persistence.ChangeRequestEntity;
import com.homeservice.api.scheduling.persistence.ChangeRequestRepository;
import com.homeservice.api.scheduling.persistence.OccurrenceEntity;
import com.homeservice.api.scheduling.persistence.OccurrenceRepository;
import com.homeservice.api.scheduling.persistence.ScheduleEntity;
import com.homeservice.api.scheduling.persistence.ScheduleRepository;
import com.homeservice.api.scheduling.policy.ChargeOutcome;
import com.homeservice.api.scheduling.policy.ExtensionDecision;
import com.homeservice.api.scheduling.policy.NoticeChargeQuote;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.scheduling.policy.PolicyService;
import com.homeservice.api.scheduling.policy.PolicyVersion;
import com.homeservice.api.scheduling.policy.ReplacementQuote;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Change requests (Design §4.3, §8.5): reschedule, skip, pause, extension, scope change and
 * replacement, each requested, then approved and applied, or declined, or expired.
 * <p>
 * <b>Requesting</b> ({@link #request}) checks the request against the agreement and its
 * occurrence, and evaluates it with the policy version the agreement holds (P0.22), against the
 * agreed price: a request the policy does not allow is refused and not recorded; one it allows is
 * recorded with the policy version, the time and the charge, so its cost can be explained later.
 * That evaluation is the only one (P0.22: evaluate once, in the request's transaction): approving,
 * applying, expiry and billing use the stored result and never call the policy again. An expiry
 * timer (P0.10) is scheduled with it.
 * <p>
 * <b>Deciding.</b> Operations decide every kind except an extension, which the customer decides
 * (Design §6.6). {@link #approve} records the approval and applies the change in the same
 * transaction: the occurrences change, the status history has both steps, and
 * {@link ChangeRequestStatusChanged} and {@link OccurrenceStatusChanged} events go out through the
 * outbox. Billing invoices the charge from the event (P0.26); assignment follows the changed
 * occurrences.
 * <p>
 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, open question 7): the charge is the one evaluated when the
 * customer asked, not when operations approved, so a slow approval cannot turn a free change into
 * a paid one. The design does not say which time counts.
 * <p>
 * <b>Market scope.</b> Every method works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope} and never enters one.
 */
@Service
public class ChangeRequestService {

	/**
	 * Who applies an approved request, and so who changes its occurrences and agreement: the
	 * platform, on the approver's decision (see {@link ChangeRequestLifecycle}).
	 */
	static final Actor APPLIER = Actor.system("change-request");

	/** Who pauses and resumes an agreement when a pause's timer fires. */
	static final Actor PAUSE_TIMER = Actor.system("agreement-pause");

	/** The expiry timer's action. */
	static final String EXPIRE_ACTION = "scheduling.change-request.expire";

	/** The timer that pauses the agreement when a pause starts. */
	static final String PAUSE_START_ACTION = "scheduling.agreement.pause-start";

	/** The timer that resumes the agreement when a pause ends. */
	static final String PAUSE_END_ACTION = "scheduling.agreement.pause-end";

	private final AgreementService agreements;

	private final ScheduleRepository schedules;

	private final OccurrenceRepository occurrences;

	private final ChangeRequestRepository requests;

	private final OccurrenceGenerator generator;

	private final OccurrenceTransitions occurrenceTransitions;

	private final PolicyService policies;

	private final BusinessCalendarService calendar;

	private final CurrencyDefinitions currencies;

	private final StatusHistory history;

	private final Timers timers;

	private final ApplicationEventPublisher events;

	private final SchedulingProperties properties;

	private final Clock clock;

	ChangeRequestService(AgreementService agreements, ScheduleRepository schedules, OccurrenceRepository occurrences,
			ChangeRequestRepository requests, OccurrenceGenerator generator,
			OccurrenceTransitions occurrenceTransitions, PolicyService policies, BusinessCalendarService calendar,
			CurrencyDefinitions currencies, StatusHistory history, Timers timers, ApplicationEventPublisher events,
			SchedulingProperties properties, Clock clock) {
		this.agreements = agreements;
		this.schedules = schedules;
		this.occurrences = occurrences;
		this.requests = requests;
		this.generator = generator;
		this.occurrenceTransitions = occurrenceTransitions;
		this.policies = policies;
		this.calendar = calendar;
		this.currencies = currencies;
		this.history = history;
		this.timers = timers;
		this.events = events;
		this.properties = properties;
		this.clock = clock;
	}

	/**
	 * Records a change request, evaluated with the agreement's policy.
	 * @param requestedBy the customer or staff on their behalf; for an extension, the provider or
	 * staff
	 * @param source the channel, for example {@code customer-app}
	 * @param reason why, shown in the timeline (never personal data)
	 * @throws ChangeRequestRefusedException if the request is not possible (see its reason)
	 * @throws PolicyNotConfiguredException if the kind needs a policy the agreement does not hold
	 * @throws AgreementNotFoundException if the agreement does not exist in the current market
	 * @throws OccurrenceNotFoundException if the occurrence does not exist in the current market
	 */
	@Transactional
	public ChangeRequestView request(NewChangeRequest change, Actor requestedBy, String source,
			@Nullable String reason) {
		Instant now = this.clock.instant();
		OccurrenceEntity occurrence = switch (change) {
			case NewChangeRequest.Reschedule reschedule -> this.agreements.occurrenceEntity(reschedule.occurrenceId());
			case NewChangeRequest.Skip skip -> this.agreements.occurrenceEntity(skip.occurrenceId());
			case NewChangeRequest.Extension extension -> this.agreements.occurrenceEntity(extension.occurrenceId());
			case NewChangeRequest.Pause pause -> null;
			case NewChangeRequest.ScopeChange scopeChange -> null;
			case NewChangeRequest.Replacement replacement -> null;
		};
		AgreementEntity agreement = this.agreements.agreement(switch (change) {
			case NewChangeRequest.Pause pause -> pause.agreementId();
			case NewChangeRequest.ScopeChange scopeChange -> scopeChange.agreementId();
			case NewChangeRequest.Replacement replacement -> replacement.agreementId();
			default -> Objects.requireNonNull(occurrence).getAgreementId();
		});
		ChangeRequestKind kind = change.kind();
		checkCommon(kind, agreement, occurrence, requestedBy);
		Instant expiresAt = expiry(kind, occurrence, now);
		ChangeRequestEntity request = switch (change) {
			case NewChangeRequest.Reschedule reschedule -> reschedule(reschedule, agreement,
					Objects.requireNonNull(occurrence), requestedBy, expiresAt, now);
			case NewChangeRequest.Skip skip -> skip(agreement, Objects.requireNonNull(occurrence), requestedBy,
					expiresAt, now);
			case NewChangeRequest.Pause pause -> pause(pause, agreement, requestedBy, expiresAt, now);
			case NewChangeRequest.Extension extension -> extension(extension, agreement,
					Objects.requireNonNull(occurrence), requestedBy, expiresAt, now);
			case NewChangeRequest.ScopeChange scopeChange -> scopeChange(scopeChange, agreement, requestedBy,
					expiresAt, now);
			case NewChangeRequest.Replacement replacement -> replacement(agreement, requestedBy, expiresAt, now);
		};
		request = this.requests.save(request);
		UUID marketId = MarketScope.require();
		this.history.recordTransition(StatusChange.created(SchedulingRecords.CHANGE_REQUEST, request.id(), marketId,
				request.getStatus(), "REQUEST", requestedBy, source, reason, now));
		this.timers.schedule(new TimerRequest(target(request), EXPIRE_ACTION, expiresAt, Map.of(),
				EXPIRE_ACTION + ":" + request.id()));
		this.events.publishEvent(new ChangeRequestStatusChanged(UuidV7.next(), marketId, request.id(),
				request.getAgreementId(), request.getOccurrenceId(), kind, null, request.getStatus()));
		return view(request);
	}

	/**
	 * Approves a request and applies it, in one transaction. Operations (staff, or the system)
	 * approve every kind but an extension, which the customer approves. The platform then applies
	 * it as {@link #APPLIER}.
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the request is
	 * not awaiting a decision, the actor may not decide it, or its target can no longer change
	 * @throws ChangeRequestRefusedException if its decision time has passed ({@code EXPIRED}), a
	 * customer is not the agreement's payer ({@code NOT_A_PARTY}), or applying it is no longer
	 * possible (a reschedule whose new start has passed, a pause that is already over, a scope
	 * change of a one-time order whose visit has become locked)
	 * @throws ChangeRequestNotFoundException if the current market has no such request
	 */
	@Transactional
	public ChangeRequestView approve(UUID changeRequestId, Actor actor, String source, @Nullable String reason) {
		ChangeRequestEntity request = entity(changeRequestId);
		checkDecision(request, actor);
		transition(request,
				actor.type() == ActorType.CUSTOMER ? ChangeRequestEvent.CUSTOMER_APPROVE : ChangeRequestEvent.APPROVE,
				actor, source, reason);
		transition(request, ChangeRequestEvent.APPLY, APPLIER, source, null);
		return view(request);
	}

	/**
	 * Declines a request: nothing changes.
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the request is
	 * not awaiting a decision or the actor may not decide it
	 * @throws ChangeRequestRefusedException if its decision time has passed ({@code EXPIRED}) or a
	 * customer is not the agreement's payer ({@code NOT_A_PARTY})
	 * @throws ChangeRequestNotFoundException if the current market has no such request
	 */
	@Transactional
	public ChangeRequestView decline(UUID changeRequestId, Actor actor, String source, @Nullable String reason) {
		ChangeRequestEntity request = entity(changeRequestId);
		checkDecision(request, actor);
		transition(request,
				actor.type() == ActorType.CUSTOMER ? ChangeRequestEvent.CUSTOMER_DECLINE : ChangeRequestEvent.DECLINE,
				actor, source, reason);
		return view(request);
	}

	/**
	 * A change request.
	 * @throws ChangeRequestNotFoundException if the current market has no such request
	 */
	@Transactional(readOnly = true)
	public ChangeRequestView get(UUID changeRequestId) {
		return view(entity(changeRequestId));
	}

	/** An agreement's change requests, oldest first. */
	@Transactional(readOnly = true)
	public List<ChangeRequestView> forAgreement(UUID agreementId) {
		this.agreements.agreement(agreementId);
		return this.requests.findByAgreementIdOrderByCreatedAtAscIdAsc(agreementId).stream().map(this::view).toList();
	}

	/** A change request's status history, from its request. */
	@Transactional(readOnly = true)
	public List<StatusHistoryEntry> history(UUID changeRequestId) {
		entity(changeRequestId);
		return this.history.timeline(MarketScope.require(), SchedulingRecords.CHANGE_REQUEST, changeRequestId);
	}

	/** Expires a request nobody decided in time; the expiry timer's work. Does nothing otherwise. */
	@Transactional
	void expire(UUID changeRequestId) {
		ChangeRequestEntity request = entity(changeRequestId);
		if (request.getStatus() == ChangeRequestStatus.REQUESTED) {
			transition(request, ChangeRequestEvent.EXPIRE, Actor.system("change-request-expiry"), "system", null);
		}
	}

	/**
	 * A pause starts (its timer's work): the agreement pauses, if the pause is still applied and
	 * the agreement still active. Already paused (an adjacent pause ran first) is fine.
	 */
	@Transactional
	void startPause(UUID changeRequestId) {
		Optional<ChangeRequestEntity> pause = appliedPause(changeRequestId);
		if (pause.isEmpty()) {
			return;
		}
		AgreementEntity agreement = this.agreements.agreement(pause.get().getAgreementId());
		if (agreement.getStatus() == AgreementStatus.ACTIVE) {
			this.agreements.apply(agreement, AgreementEvent.PAUSE, PAUSE_TIMER, "system", "pause-started");
		}
	}

	/**
	 * A pause ends (its timer's work): a paused agreement resumes, unless another applied pause
	 * covers the day it would resume on. That holds in whichever order an adjacent pause's start
	 * and this end run.
	 * <p>
	 * This end resumes an agreement paused for any reason, and a pause continuing an adjacent one
	 * cannot tell a staff pause from it (see {@link #continuesAppliedPause}). An unpaid cycle (Plan
	 * P1.R1) does not pause the agreement: it holds the visits ({@link AgreementService#setUnpaidHold}),
	 * and a pause ending leaves that hold as it is.
	 */
	@Transactional
	void endPause(UUID changeRequestId) {
		Optional<ChangeRequestEntity> pause = appliedPause(changeRequestId);
		if (pause.isEmpty()) {
			return;
		}
		AgreementEntity agreement = this.agreements.agreement(pause.get().getAgreementId());
		if (agreement.getStatus() != AgreementStatus.PAUSED) {
			return;
		}
		LocalDate resumesOn = Objects.requireNonNull(pause.get().getPauseEndsOn()).plusDays(1);
		boolean coveredByAnother = this.requests
			.findByAgreementIdAndKindAndStatus(agreement.id(), ChangeRequestKind.PAUSE, ChangeRequestStatus.APPLIED)
			.stream()
			.filter(other -> !other.id().equals(changeRequestId))
			.map(OccurrenceGenerator::pause)
			.anyMatch(other -> other.covers(resumesOn));
		if (!coveredByAnother) {
			this.agreements.apply(agreement, AgreementEvent.RESUME, PAUSE_TIMER, "system", "pause-ended");
		}
	}

	private Optional<ChangeRequestEntity> appliedPause(UUID changeRequestId) {
		MarketScope.require();
		return this.requests.findById(changeRequestId)
			.filter(request -> request.getKind() == ChangeRequestKind.PAUSE
					&& request.getStatus() == ChangeRequestStatus.APPLIED);
	}

	/**
	 * Applies one event of the change-request table, with its history, its side effects and the
	 * event. Every change-request status change goes through here.
	 */
	@Transactional
	TransitionResult<ChangeRequestStatus, ChangeRequestEvent> transition(ChangeRequestEntity request,
			ChangeRequestEvent event, Actor actor, String source, @Nullable String reason) {
		AgreementEntity agreement = this.agreements.agreement(request.getAgreementId());
		TransitionResult<ChangeRequestStatus, ChangeRequestEvent> result = ChangeRequestLifecycle.TABLE.apply(
				request.getStatus(), event, actor,
				new ChangeRequestLifecycle.Context(request.getKind(), targetChangeable(request, agreement)));
		Instant now = this.clock.instant();
		request.moveTo(result.to(), now);
		UUID marketId = MarketScope.require();
		this.history.recordTransition(SchedulingRecords.CHANGE_REQUEST, request.id(), marketId, result, source, reason,
				now);
		for (SideEffect sideEffect : result.sideEffects()) {
			if (sideEffect.equals(ChangeRequestLifecycle.CANCEL_EXPIRY_TIMER)) {
				this.timers.cancel(target(request), EXPIRE_ACTION);
			}
			else if (sideEffect.equals(ChangeRequestLifecycle.APPLY_CHANGE)) {
				applyChange(request, agreement, actor, source, now);
			}
			else {
				throw new IllegalStateException("Unknown side effect " + sideEffect);
			}
		}
		this.events.publishEvent(new ChangeRequestStatusChanged(UuidV7.next(), marketId, request.id(),
				request.getAgreementId(), request.getOccurrenceId(), request.getKind(), result.from(), result.to()));
		return result;
	}

	ChangeRequestEntity entity(UUID changeRequestId) {
		MarketScope.require();
		return this.requests.findById(changeRequestId)
			.orElseThrow(() -> new ChangeRequestNotFoundException(changeRequestId));
	}

	// --- Requesting ---

	private void checkCommon(ChangeRequestKind kind, AgreementEntity agreement,
			@Nullable OccurrenceEntity occurrence, Actor requestedBy) {
		if (!kind.appliesTo(agreement.getKind())) {
			throw new ChangeRequestRefusedException(Reason.KIND_NOT_FOR_AGREEMENT,
					kind + " does not apply to a " + agreement.getKind());
		}
		boolean allowedRequester = (kind == ChangeRequestKind.EXTENSION)
				? requestedBy.type() == ActorType.PROVIDER || requestedBy.type() == ActorType.STAFF
				: requestedBy.type() == ActorType.CUSTOMER || requestedBy.type() == ActorType.STAFF;
		if (!allowedRequester) {
			throw new ChangeRequestRefusedException(Reason.REQUESTER_NOT_ALLOWED,
					requestedBy.type() + " may not request a " + kind);
		}
		requirePayer(agreement, requestedBy);
		if (agreement.getStatus().isTerminal()
				|| (kind == ChangeRequestKind.PAUSE && agreement.getStatus() != AgreementStatus.ACTIVE)) {
			throw new ChangeRequestRefusedException(Reason.AGREEMENT_NOT_OPEN,
					"Agreement " + agreement.id() + " is " + agreement.getStatus());
		}
		if (occurrence != null && !occurrenceChangeable(kind, occurrence)) {
			throw new ChangeRequestRefusedException(Reason.OCCURRENCE_NOT_CHANGEABLE,
					"Occurrence " + occurrence.id() + " is " + occurrence.getStatus());
		}
		boolean open = (occurrence != null)
				? this.requests.existsByOccurrenceIdAndKindAndStatus(occurrence.id(), kind, ChangeRequestStatus.REQUESTED)
				: this.requests.existsByAgreementIdAndKindAndStatusAndOccurrenceIdIsNull(agreement.id(), kind,
						ChangeRequestStatus.REQUESTED);
		if (open) {
			throw new ChangeRequestRefusedException(Reason.ALREADY_REQUESTED, "An open " + kind + " request exists");
		}
	}

	/**
	 * Only the agreement's payer decides as a customer. Defence in depth until P0.12 ties actors to
	 * signed-in users: a customer actor's ID is the customer's ID. Staff and the system are limited
	 * by the transition table.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, owner question 4): whether
	 * the recipient (the person served, when someone else pays) may request skips, pauses or
	 * reschedules, or approve an extension. Until decided, only the payer may.
	 */
	private static void requirePayer(AgreementEntity agreement, Actor actor) {
		if (actor.type() == ActorType.CUSTOMER && !actor.id().equals(agreement.getPayerCustomerId().toString())) {
			throw new ChangeRequestRefusedException(Reason.NOT_A_PARTY,
					"Customer " + actor.id() + " is not the payer of agreement " + agreement.id());
		}
	}

	/** Before a decision: still within its decision time, and decided by a party. */
	private void checkDecision(ChangeRequestEntity request, Actor actor) {
		if (request.getStatus() == ChangeRequestStatus.REQUESTED
				&& !this.clock.instant().isBefore(request.getExpiresAt())) {
			// Left to the expiry timer, which may not have run yet.
			throw new ChangeRequestRefusedException(Reason.EXPIRED,
					"Change request " + request.id() + " expired at " + request.getExpiresAt());
		}
		requirePayer(this.agreements.agreement(request.getAgreementId()), actor);
	}

	/** A price for the agreement: in its currency, aligned to it, and not negative. */
	private CurrencyDefinition requirePrice(Money price, AgreementEntity agreement) {
		String currency = agreement.getAgreedPrice().currency();
		if (!price.currency().equals(currency)) {
			throw new ChangeRequestRefusedException(Reason.INVALID_PRICE,
					"The price is in " + price.currency() + ", the agreement in " + currency);
		}
		CurrencyDefinition definition = this.currencies.require(currency);
		if (!price.isAlignedTo(definition) || price.isNegative()) {
			throw new ChangeRequestRefusedException(Reason.INVALID_PRICE,
					"The price " + price + " is negative or finer than " + currency + " allows");
		}
		return definition;
	}

	/**
	 * When a request expires: after the response window, but never after its occurrence starts
	 * (an extension's occurrence usually has).
	 */
	private Instant expiry(ChangeRequestKind kind, @Nullable OccurrenceEntity occurrence, Instant now) {
		if (kind == ChangeRequestKind.EXTENSION) {
			return now.plus(this.properties.extensionResponseWindow());
		}
		Instant expiresAt = now.plus(this.properties.responseWindow());
		if (occurrence != null && occurrence.getStartsAt().isAfter(now) && occurrence.getStartsAt().isBefore(expiresAt)) {
			return occurrence.getStartsAt();
		}
		return expiresAt;
	}

	/**
	 * A reschedule moves one visit to a new time in the future, with the same length, never onto
	 * its own start ({@link Reason#INVALID_TIME}) or the start of another visit, generated or only
	 * planned ({@link Reason#SLOT_TAKEN}).
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, owner question 3): which
	 * other constraints the new time has (lead time or the lock window, business hours, not into a
	 * pause, not past the plan's end, not overlapping another visit; a holiday is only marked), and
	 * whether a rescheduled visit is protected from later plan changes (now it is: plan changes
	 * leave it and report it).
	 */
	private ChangeRequestEntity reschedule(NewChangeRequest.Reschedule change, AgreementEntity agreement,
			OccurrenceEntity occurrence, Actor requestedBy, Instant expiresAt, Instant now) {
		Instant newStart = OccurrencePlanner.at(change.newLocalStart(), agreement.getTimeZone());
		if (!newStart.isAfter(now)) {
			throw new ChangeRequestRefusedException(Reason.INVALID_TIME, "The new start is not in the future");
		}
		requireFreeStart(agreement, occurrence, newStart);
		Instant newEnd = newStart.plus(Duration.between(occurrence.getStartsAt(), occurrence.getEndsAt()));
		ChangeRequestEntity request = ChangeRequestEntity.reschedule(agreement.id(), occurrence.id(), requestedBy,
				expiresAt, newStart, newEnd);
		NoticeChargeQuote quote = this.policies.rescheduling(policy(agreement, PolicyKind.RESCHEDULING),
				occurrence.getStartsAt(), agreement.getAgreedPrice());
		return withNoticeCharge(request, quote);
	}

	/**
	 * A reschedule must change the start, and its new start must be free, when it is asked for and
	 * when it is applied: not another open visit's start (two open visits of one agreement never
	 * start at once; the database refuses it too), and not the start of a visit the schedule plans
	 * but has not generated yet (beyond the horizon), which would otherwise give way to the
	 * rescheduled visit when it is generated, and the customer would lose it unannounced. Nor a
	 * date a recurring plan's unpaid hold covers ({@link Reason#INVALID_TIME};
	 * {@link AgreementService#setUnpaidHold}): the visit would be made while the cycle is unpaid.
	 */
	private void requireFreeStart(AgreementEntity agreement, OccurrenceEntity rescheduled, Instant newStart) {
		if (newStart.equals(rescheduled.getStartsAt())) {
			throw new ChangeRequestRefusedException(Reason.INVALID_TIME,
					"The new start is the visit's start: nothing to reschedule");
		}
		if (UnpaidHold.covers(agreement.getUnpaidHoldFrom(), newStart, agreement.getTimeZone())) {
			throw new ChangeRequestRefusedException(Reason.INVALID_TIME,
					"The plan's visits from " + agreement.getUnpaidHoldFrom() + " are on hold for an unpaid cycle");
		}
		boolean taken = this.occurrences
			.findByAgreementIdAndStatusInOrderByStartsAtAscIdAsc(agreement.id(),
					List.copyOf(OccurrenceStatus.openStatuses()))
			.stream()
			.anyMatch(other -> !other.id().equals(rescheduled.id()) && other.getStartsAt().equals(newStart));
		if (taken) {
			throw new ChangeRequestRefusedException(Reason.SLOT_TAKEN,
					"Another visit of agreement " + agreement.id() + " starts at " + newStart);
		}
		if (this.generator.plansVisitAt(agreement, newStart)) {
			throw new ChangeRequestRefusedException(Reason.SLOT_TAKEN,
					"The schedule of agreement " + agreement.id() + " plans a visit at " + newStart);
		}
	}

	/**
	 * A skip is evaluated with the cancellation policy.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, open question 2): whether skipping one visit of a plan
	 * costs what cancelling it does. P0.22 has no skip policy; the cancellation policy is the
	 * nearest, because the visit does not happen.
	 */
	private ChangeRequestEntity skip(AgreementEntity agreement, OccurrenceEntity occurrence, Actor requestedBy,
			Instant expiresAt, Instant now) {
		ChangeRequestEntity request = ChangeRequestEntity.skip(agreement.id(), occurrence.id(), requestedBy, expiresAt);
		NoticeChargeQuote quote = this.policies.cancellation(policy(agreement, PolicyKind.CANCELLATION),
				occurrence.getStartsAt(), agreement.getAgreedPrice());
		return withNoticeCharge(request, quote);
	}

	/**
	 * A pause of whole local dates, from today on, at most the maximum long, not overlapping an
	 * applied pause, and not making a continuous pause longer than the maximum together with the
	 * applied pauses it touches (so back-to-back pauses cannot keep a plan paused for good).
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, owner question 1): whether a
	 * pause costs what skipping its visits would (it is free now), whether it may skip visits that
	 * are locked (assigned, notified, invoiced, inside the lock window; now it skips only unlocked
	 * ones and reports the rest), and whether the maximum is per pause, per continuous pause (as
	 * built) or cumulative per cycle or year, with a minimum gap between pauses.
	 */
	private ChangeRequestEntity pause(NewChangeRequest.Pause change, AgreementEntity agreement, Actor requestedBy,
			Instant expiresAt, Instant now) {
		LocalDate today = now.atZone(agreement.getTimeZone()).toLocalDate();
		if (change.startsOn().isBefore(today)) {
			throw new ChangeRequestRefusedException(Reason.INVALID_TIME, "A pause cannot start in the past");
		}
		long maximum = this.properties.maximumPause().toDays();
		long days = days(change.startsOn(), change.endsOn());
		if (days > maximum) {
			throw new ChangeRequestRefusedException(Reason.INVALID_PAUSE,
					"A pause of " + days + " days is longer than the maximum of " + maximum);
		}
		OccurrencePlanner.Pause asked = new OccurrencePlanner.Pause(change.startsOn(), change.endsOn());
		List<OccurrencePlanner.Pause> applied = this.requests
			.findByAgreementIdAndKindAndStatus(agreement.id(), ChangeRequestKind.PAUSE, ChangeRequestStatus.APPLIED)
			.stream()
			.map(OccurrenceGenerator::pause)
			.toList();
		if (applied.stream()
			.anyMatch(other -> !other.endsOn().isBefore(asked.startsOn()) && !asked.endsOn().isBefore(other.startsOn()))) {
			throw new ChangeRequestRefusedException(Reason.INVALID_PAUSE, "The pause overlaps another pause");
		}
		LocalDate runStart = asked.startsOn();
		LocalDate runEnd = asked.endsOn();
		for (boolean grew = true; grew;) {
			grew = false;
			for (OccurrencePlanner.Pause other : applied) {
				if (other.endsOn().plusDays(1).equals(runStart)) {
					runStart = other.startsOn();
					grew = true;
				}
				if (other.startsOn().equals(runEnd.plusDays(1))) {
					runEnd = other.endsOn();
					grew = true;
				}
			}
		}
		if (days(runStart, runEnd) > maximum) {
			throw new ChangeRequestRefusedException(Reason.INVALID_PAUSE, "With the pauses it touches the plan would be paused for "
					+ days(runStart, runEnd) + " days, longer than the maximum of " + maximum);
		}
		return ChangeRequestEntity.pause(agreement.id(), requestedBy, expiresAt, change.startsOn(), change.endsOn());
	}

	private static long days(LocalDate startsOn, LocalDate endsOn) {
		return ChronoUnit.DAYS.between(startsOn, endsOn) + 1;
	}

	private ChangeRequestEntity extension(NewChangeRequest.Extension change, AgreementEntity agreement,
			OccurrenceEntity occurrence, Actor requestedBy, Instant expiresAt, Instant now) {
		ExtensionDecision decision = this.policies.extension(policy(agreement, PolicyKind.OVERTIME),
				occurrence.getExtension(), change.extra());
		if (!decision.allowed()) {
			throw new ChangeRequestRefusedException(Reason.NOT_ALLOWED_BY_POLICY,
					"The overtime policy does not allow it: " + decision.refusal());
		}
		ChangeRequestEntity request = ChangeRequestEntity.extension(agreement.id(), occurrence.id(), requestedBy,
				expiresAt, change.extra());
		Money price = change.price();
		request.recordEvaluation(decision.policy(), decision.evaluatedAt(),
				price.isZero() ? ChargeOutcome.FREE : ChargeOutcome.FEE, price, requirePrice(price, agreement), null);
		return request;
	}

	private ChangeRequestEntity scopeChange(NewChangeRequest.ScopeChange change, AgreementEntity agreement,
			Actor requestedBy, Instant expiresAt, Instant now) {
		try {
			NewAgreement.requireRuleFor(agreement.getKind(), change.schedule());
		}
		catch (IllegalArgumentException ex) {
			throw new ChangeRequestRefusedException(Reason.INVALID_TIME, ex.getMessage());
		}
		if (change.schedule() instanceof ScheduleRule.OneTime oneTime) {
			checkOneTimeScopeChange(agreement, oneTime, now);
		}
		int number = this.schedules.findByAgreementIdOrderByNumber(agreement.id())
			.stream()
			.mapToInt(ScheduleEntity::getNumber)
			.max()
			.orElse(0) + 1;
		ScheduleEntity proposed = this.schedules.save(new ScheduleEntity(agreement.id(), number, change.schedule()));
		Money newPrice = change.newAgreedPrice();
		return ChangeRequestEntity.scopeChange(agreement.id(), requestedBy, expiresAt, proposed.id(), newPrice,
				(newPrice != null) ? requirePrice(newPrice, agreement) : null);
	}

	/**
	 * A one-time order has exactly one occurrence, so its scope change must be able to replace it:
	 * the occurrence must be unlocked, and the new visit must start after the lock window.
	 */
	private void checkOneTimeScopeChange(AgreementEntity agreement, ScheduleRule.OneTime rule, Instant now) {
		Instant newStart = OccurrencePlanner.at(rule.date().atTime(rule.startTime()), agreement.getTimeZone());
		if (!newStart.isAfter(now.plus(this.properties.lockWindow()))) {
			throw new ChangeRequestRefusedException(Reason.INVALID_TIME,
					"The new visit must start after the lock window; reschedule the visit instead");
		}
		boolean locked = this.occurrences
			.findByAgreementIdAndStatusInOrderByStartsAtAscIdAsc(agreement.id(), List.of(OccurrenceStatus.values()))
			.stream()
			.anyMatch(occurrence -> occurrence.getStatus().isOpen()
					&& occurrence.isLockedAt(now, this.properties.lockWindow()));
		if (locked) {
			throw new ChangeRequestRefusedException(Reason.OCCURRENCE_LOCKED,
					"The order's visit is locked; reschedule it instead");
		}
	}

	private ChangeRequestEntity replacement(AgreementEntity agreement, Actor requestedBy, Instant expiresAt,
			Instant now) {
		ScheduleEntity first = this.schedules.findByAgreementIdOrderByNumber(agreement.id())
			.stream()
			.min(Comparator.comparingInt(ScheduleEntity::getNumber))
			.orElseThrow();
		ScheduleRule rule = first.rule();
		// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, owner question 8): the
		// trial is counted from the placement's first scheduled day, not from START_TRIAL (payment).
		Instant placementStart = OccurrencePlanner.at(rule.startsOn().atTime(rule.startTime()), agreement.getTimeZone());
		ReplacementQuote quote = this.policies.customerReplacement(policy(agreement, PolicyKind.REPLACEMENT),
				placementStart, agreement.getTimeZone(), agreement.getAgreedPrice());
		if (!quote.outcome().allowed()) {
			throw new ChangeRequestRefusedException(Reason.NOT_ALLOWED_BY_POLICY,
					"The replacement policy does not allow it now");
		}
		ChangeRequestEntity request = ChangeRequestEntity.replacement(agreement.id(), requestedBy, expiresAt);
		Money fee = Objects.requireNonNull(quote.fee());
		request.recordEvaluation(quote.policy(), quote.evaluatedAt(), quote.outcome(), fee,
				this.currencies.require(fee.currency()), null);
		return request;
	}

	private ChangeRequestEntity withNoticeCharge(ChangeRequestEntity request, NoticeChargeQuote quote) {
		if (!quote.outcome().allowed()) {
			throw new ChangeRequestRefusedException(Reason.NOT_ALLOWED_BY_POLICY,
					"The " + request.getKind() + " is not allowed now by " + quote.policy().ref());
		}
		Money fee = Objects.requireNonNull(quote.fee());
		request.recordEvaluation(quote.policy(), quote.evaluatedAt(), quote.outcome(), fee,
				this.currencies.require(fee.currency()), quote.providerCompensated());
		return request;
	}

	private static ConfigVersionRef policy(AgreementEntity agreement, PolicyKind kind) {
		return agreement.policy(kind)
			.map(PolicyVersion::ref)
			.orElseThrow(() -> new PolicyNotConfiguredException(agreement.id(), kind));
	}

	// --- Applying ---

	/** Whether the request's target can still take the change (the APPLY row's guard). */
	private boolean targetChangeable(ChangeRequestEntity request, AgreementEntity agreement) {
		if (agreement.getStatus().isTerminal()) {
			return false;
		}
		UUID occurrenceId = request.getOccurrenceId();
		if (occurrenceId != null) {
			return occurrenceChangeable(request.getKind(), this.agreements.occurrenceEntity(occurrenceId));
		}
		if (request.getKind() != ChangeRequestKind.PAUSE) {
			return true;
		}
		return agreement.getStatus() == AgreementStatus.ACTIVE
				|| agreement.getStatus() == AgreementStatus.PAUSED && continuesAppliedPause(request, agreement);
	}

	/**
	 * Whether the pause starts the day after an applied pause ends: the agreement is then taken to
	 * be paused by that pause (its end has not run yet), and this one continues it. Paused for any
	 * other reason, the agreement cannot take a pause.
	 * <p>
	 * Residual, with the P1.R1 note on {@link #endPause}: who paused the agreement is not recorded.
	 * If staff pause it (through {@link AgreementService#transition}) after the adjacent pause's end
	 * ran and before this one is approved, this one is accepted as a continuation, and its end then
	 * resumes the staff pause. The window is short (this pause starts on or after its request day,
	 * and its approval is bounded by {@code expiresAt}); P1.R1, which adds a second reason to pause,
	 * should record the pause's owner.
	 */
	private boolean continuesAppliedPause(ChangeRequestEntity request, AgreementEntity agreement) {
		LocalDate startsOn = Objects.requireNonNull(request.getPauseStartsOn());
		return this.requests
			.findByAgreementIdAndKindAndStatus(agreement.id(), ChangeRequestKind.PAUSE, ChangeRequestStatus.APPLIED)
			.stream()
			.anyMatch(other -> Objects.requireNonNull(other.getPauseEndsOn()).plusDays(1).equals(startsOn));
	}

	private static boolean occurrenceChangeable(ChangeRequestKind kind, OccurrenceEntity occurrence) {
		return switch (kind) {
			case RESCHEDULE -> OccurrenceLifecycle.allows(occurrence.getStatus(), OccurrenceEvent.RESCHEDULE);
			case SKIP -> OccurrenceLifecycle.allows(occurrence.getStatus(), OccurrenceEvent.SKIP);
			case EXTENSION -> occurrence.getStatus().isOpen();
			case PAUSE, SCOPE_CHANGE, REPLACEMENT -> true;
		};
	}

	private void applyChange(ChangeRequestEntity request, AgreementEntity agreement, Actor actor, String source,
			Instant now) {
		// Every applied change moves the agreement's version, so it and a concurrent unpaid hold
		// (which read the hold, or the visits, the other one changes) never both commit.
		this.agreements.touch(agreement);
		switch (request.getKind()) {
			case RESCHEDULE -> applyReschedule(request, agreement, actor, source, now);
			case SKIP -> this.occurrenceTransitions.apply(
					this.agreements.occurrenceEntity(Objects.requireNonNull(request.getOccurrenceId())),
					OccurrenceEvent.SKIP, actor, source, "skip-requested", request.id());
			case PAUSE -> applyPause(request, agreement, actor, source, now);
			case EXTENSION -> applyExtension(request);
			case SCOPE_CHANGE -> applyScopeChange(request, agreement, actor, source, now);
			case REPLACEMENT -> {
				// Finding the replacement is provider assignment's work (P1.C1), from the event.
			}
		}
	}

	private void applyReschedule(ChangeRequestEntity request, AgreementEntity agreement, Actor actor, String source,
			Instant now) {
		Instant newStart = Objects.requireNonNull(request.getNewStartsAt());
		// Approved late: never a visit in the past. (Whether it must also be after the lock window
		// is owner question 3, see reschedule.)
		if (!newStart.isAfter(now)) {
			throw new ChangeRequestRefusedException(Reason.INVALID_TIME, "The new start " + newStart + " has passed");
		}
		OccurrenceEntity old = this.agreements.occurrenceEntity(Objects.requireNonNull(request.getOccurrenceId()));
		requireFreeStart(agreement, old, newStart);
		this.occurrenceTransitions.apply(old, OccurrenceEvent.RESCHEDULE, actor, source, "rescheduled", request.id());
		ZoneId zone = agreement.getTimeZone();
		boolean holiday = this.calendar.calendar().isHoliday(newStart.atZone(zone).toLocalDate());
		OccurrenceEntity replacement = this.occurrences.save(new OccurrenceEntity(agreement.id(), old.getScheduleId(),
				null, newStart, Objects.requireNonNull(request.getNewEndsAt()), zone, holiday, old.id()));
		// Its length includes the old visit's approved extensions, and so does its extension.
		replacement.carryExtension(old.getExtension());
		this.occurrenceTransitions.recordCreated(replacement, "RESCHEDULE", actor, source, "replaces " + old.id());
		request.recordReplacementOccurrence(replacement.id());
	}

	/**
	 * Applies a pause from now on, never to the past: generation skips the plan's unlocked
	 * occurrences in the pause that have not started (a locked one stays, and is reported in
	 * {@link OccurrencesGenerated#keptLocked()}), and leaves the paused dates out from then on. The
	 * agreement pauses now if the pause has started, else by timer, and resumes by timer when it
	 * ends. A pause that is already over when approved is refused.
	 */
	private void applyPause(ChangeRequestEntity request, AgreementEntity agreement, Actor actor, String source,
			Instant now) {
		ZoneId zone = agreement.getTimeZone();
		LocalDate startsOn = Objects.requireNonNull(request.getPauseStartsOn());
		LocalDate endsOn = Objects.requireNonNull(request.getPauseEndsOn());
		if (endsOn.isBefore(now.atZone(zone).toLocalDate())) {
			throw new ChangeRequestRefusedException(Reason.INVALID_PAUSE, "The pause ended on " + endsOn);
		}
		Instant from = OccurrencePlanner.startOf(startsOn, zone);
		Instant until = OccurrencePlanner.startOf(endsOn.plusDays(1), zone);
		this.generator.generate(agreement, actor, source, request.id());
		if (!from.isAfter(now)) {
			// Already paused: an adjacent pause whose end has not run yet; its end sees this one.
			if (agreement.getStatus() != AgreementStatus.PAUSED) {
				this.agreements.apply(agreement, AgreementEvent.PAUSE, actor, source, "pause-started");
			}
		}
		else {
			this.timers.schedule(new TimerRequest(target(request), PAUSE_START_ACTION, from, Map.of(),
					PAUSE_START_ACTION + ":" + request.id()));
		}
		this.timers.schedule(new TimerRequest(target(request), PAUSE_END_ACTION, until, Map.of(),
				PAUSE_END_ACTION + ":" + request.id()));
	}

	/**
	 * Extends the occurrence by what the request asked. The overtime policy was evaluated when the
	 * extension was requested and is not evaluated again (P0.22: evaluate once). Nothing can have
	 * extended the occurrence since: only one extension request per occurrence can be open (a
	 * partial unique index), and approving applies it in the same transaction.
	 */
	private void applyExtension(ChangeRequestEntity request) {
		OccurrenceEntity occurrence = this.agreements.occurrenceEntity(Objects.requireNonNull(request.getOccurrenceId()));
		occurrence.extend(Objects.requireNonNull(request.getExtension()));
	}

	/**
	 * The proposed schedule takes effect after the lock window (inside it nothing changes
	 * automatically), the previous one ends there, the agreed price changes if the request says
	 * so, and generation regenerates the unlocked future occurrences.
	 */
	private void applyScopeChange(ChangeRequestEntity request, AgreementEntity agreement, Actor actor, String source,
			Instant now) {
		List<ScheduleEntity> versions = this.schedules.findByAgreementIdOrderByNumber(agreement.id());
		ScheduleEntity proposed = versions.stream()
			.filter(schedule -> schedule.id().equals(request.getProposedScheduleId()))
			.findFirst()
			.orElseThrow();
		if (proposed.rule() instanceof ScheduleRule.OneTime oneTime) {
			checkOneTimeScopeChange(agreement, oneTime, now);
		}
		Instant effectiveFrom = now.plus(this.properties.lockWindow());
		versions.stream()
			.filter(schedule -> schedule.isEffective() && schedule.getEffectiveUntil() == null)
			.forEach(current -> current.endAt(effectiveFrom));
		proposed.takeEffect(effectiveFrom);
		Money newPrice = request.getNewAgreedPrice();
		if (newPrice != null) {
			// OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, owner question 7): the
			// new price applies from approval, although the new schedule starts after the lock window,
			// so requests in between are evaluated against it; and a scope change is never charged.
			agreement.reprice(newPrice, requirePrice(newPrice, agreement));
		}
		this.schedules.flush();
		this.generator.generate(agreement, actor, source, request.id());
	}

	private ChangeRequestView view(ChangeRequestEntity request) {
		UUID proposedId = request.getProposedScheduleId();
		ScheduleEntity proposed = (proposedId != null) ? this.schedules.findById(proposedId).orElseThrow() : null;
		return SchedulingViews.changeRequest(request, proposed);
	}

	private static TimerTarget target(ChangeRequestEntity request) {
		return TimerTarget.of(SchedulingRecords.CHANGE_REQUEST, request.id());
	}

}
