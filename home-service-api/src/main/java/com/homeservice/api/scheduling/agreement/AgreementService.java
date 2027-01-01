package com.homeservice.api.scheduling.agreement;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.scheduling.persistence.AgreementEntity;
import com.homeservice.api.scheduling.persistence.AgreementRepository;
import com.homeservice.api.scheduling.persistence.JobDetailsSnapshot;
import com.homeservice.api.scheduling.persistence.OccurrenceEntity;
import com.homeservice.api.scheduling.persistence.OccurrenceRepository;
import com.homeservice.api.scheduling.persistence.ScheduleEntity;
import com.homeservice.api.scheduling.persistence.ScheduleRepository;
import com.homeservice.api.scheduling.persistence.ServiceLocationSnapshot;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.scheduling.policy.PolicyService;
import com.homeservice.api.scheduling.policy.PolicyVersion;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.reference.ReferenceCodeGenerator;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.SideEffect;
import com.homeservice.api.shared.statemachine.TransitionResult;

/**
 * The agreement module's published API (Design §4.3, §15.7): agreements, their schedules and
 * occurrences.
 * <p>
 * <b>Creating an agreement</b> is the booking module's entry point:
 * {@link #createFromAcceptedOffer} when a customer accepts an offer (Plan P1.A1). It records the
 * policy versions in force (P0.22), takes the first schedule into effect, and generates the
 * occurrences up to the rolling horizon.
 * <p>
 * <b>Service location.</b> The agreement keeps where the service is, as booking passed it
 * ({@link NewServiceLocation}), and other modules read it with {@link #serviceLocation} and
 * {@link #serviceLocations}, never from {@link AgreementView}, so the address reaches only the
 * code that asks for it (Plan P1.SL).
 * <p>
 * <b>Job details.</b> The agreement also keeps what the job is, as booking passed it
 * ({@link NewJobDetails}) with the service's risk tier from the catalogue: the service, variant and
 * risk-tier codes, read with {@link #agreedService} and {@link #agreedServices}, and the
 * recipient's first name and the customer's notes, personal data read apart with {@link #jobCard}
 * and {@link #jobCards} (Plan P1.SL2).
 * <p>
 * <b>Changes</b> to schedules and occurrences go through change requests
 * ({@link ChangeRequestService}). The agreement's own lifecycle goes through {@link #transition},
 * for billing (first payment), operations and timers. Assignment, notifications and billing lock
 * the occurrences they have committed to with {@link #lock}, so that a plan change leaves them
 * alone.
 * <p>
 * <b>Market scope.</b> Every method works in the caller's
 * {@link com.homeservice.api.shared.market.MarketScope} and never enters one; without one it
 * throws {@link com.homeservice.api.shared.market.MarketScopeRequiredException}.
 */
@Service
public class AgreementService {

	/** The reason of a visit skipped by an unpaid hold ({@link #setUnpaidHold}), in its history. */
	static final String UNPAID_HOLD = "unpaid-hold";

	/** The reason recorded on a visit restored when a plan's unpaid hold is released. */
	static final String UNPAID_HOLD_RELEASED = "unpaid-hold-released";

	private final AgreementRepository agreements;

	private final ScheduleRepository schedules;

	private final OccurrenceRepository occurrences;

	private final OccurrenceGenerator generator;

	private final OccurrenceTransitions occurrenceTransitions;

	private final PolicyService policies;

	private final CurrencyDefinitions currencies;

	private final ReferenceCodeGenerator references;

	private final StatusHistory history;

	private final ApplicationEventPublisher events;

	private final SchedulingProperties properties;

	private final ServiceLocations serviceLocations;

	private final JobDetails jobDetails;

	private final Clock clock;

	private final EntityManager entityManager;

	AgreementService(AgreementRepository agreements, ScheduleRepository schedules, OccurrenceRepository occurrences,
			OccurrenceGenerator generator, OccurrenceTransitions occurrenceTransitions, PolicyService policies,
			CurrencyDefinitions currencies, ReferenceCodeGenerator references, StatusHistory history,
			ApplicationEventPublisher events, SchedulingProperties properties, ServiceLocations serviceLocations,
			JobDetails jobDetails, Clock clock, EntityManager entityManager) {
		this.agreements = agreements;
		this.schedules = schedules;
		this.occurrences = occurrences;
		this.generator = generator;
		this.occurrenceTransitions = occurrenceTransitions;
		this.policies = policies;
		this.currencies = currencies;
		this.references = references;
		this.history = history;
		this.events = events;
		this.properties = properties;
		this.serviceLocations = serviceLocations;
		this.jobDetails = jobDetails;
		this.clock = clock;
		this.entityManager = entityManager;
	}

	/**
	 * Creates the agreement for an accepted offer, awaiting payment, with its first schedule in
	 * effect from now and its occurrences generated up to the horizon. Idempotent per offer: for an
	 * offer that already has an agreement, that agreement is returned unchanged.
	 * <p>
	 * The policies are the versions in force now for the agreement's policy key, one per kind
	 * that has one ({@link PolicyService#activeAt}); a kind without one is simply absent, and a
	 * change request that needs it is refused ({@link PolicyNotConfiguredException}).
	 * <p>
	 * A version archived before it took effect (a cancelled schedule, P0.22 open question N3) can
	 * never be held: refs are taken only here, only through {@code activeAt}, which never returns
	 * one, and {@link NewAgreement} carries a policy key, not refs. Every version an agreement holds
	 * was therefore in force when the agreement was made, and keeps deciding for it after it is
	 * superseded or archived, as the agreement's terms. A future way of passing refs in (an offer
	 * that pins them) must refuse a version whose archive time is before its effective time.
	 * @param acceptedBy who accepted the offer (the customer, or staff on their behalf)
	 * @param source the channel, for example {@code customer-app}
	 * @throws IllegalArgumentException if the agreed price is finer than its currency allows, or a
	 * one-time order's visit does not start in the future
	 * @throws InvalidServiceLocationException if the service location does not fit the market's
	 * address schema, has no map pin, its zone does not cover the pin or is in another city than
	 * the address, or the agreement's time zone is not that city's
	 * @throws InvalidJobDetailsException if the job details name a service the market's catalogue
	 * has no active one of, or a variant the service has no active one of
	 * @throws NotAgreementPartyException if a customer other than the payer accepted it
	 * @throws OfferAlreadyAgreedException if the offer already has an agreement with other terms
	 * (two concurrent first calls for one offer fail one of them on the unique offer key instead)
	 */
	@Transactional
	public AgreementView createFromAcceptedOffer(NewAgreement agreement, Actor acceptedBy, String source) {
		if (acceptedBy.type() == ActorType.CUSTOMER && !acceptedBy.id().equals(agreement.payerCustomerId().toString())) {
			throw new NotAgreementPartyException(acceptedBy.id(), agreement.offerId());
		}
		Optional<AgreementEntity> existing = this.agreements.findByOfferId(agreement.offerId());
		if (existing.isPresent()) {
			requireSameTerms(existing.get(), agreement);
			return view(existing.get());
		}
		Instant now = this.clock.instant();
		if (agreement.schedule() instanceof ScheduleRule.OneTime oneTime && !OccurrencePlanner
			.at(oneTime.date().atTime(oneTime.startTime()), agreement.serviceTimeZone())
			.isAfter(now)) {
			throw new IllegalArgumentException("A one-time order's visit must start in the future");
		}
		Map<PolicyKind, PolicyVersion> inForce = new EnumMap<>(PolicyKind.class);
		for (PolicyKind kind : PolicyKind.values()) {
			this.policies.activeAt(kind, agreement.policyKey(), now).ifPresent(version -> inForce.put(kind, version));
		}
		ServiceLocationSnapshot serviceLocation = (agreement.serviceLocation() != null)
				? this.serviceLocations.take(agreement.serviceLocation(), agreement.serviceTimeZone(), now) : null;
		JobDetailsSnapshot jobDetails = (agreement.jobDetails() != null)
				? this.jobDetails.take(agreement.jobDetails(), now) : null;
		HolidayRule holidayRule = (agreement.holidayRule() != null) ? agreement.holidayRule()
				: this.properties.defaultHolidayRule();
		String reference = this.references
			.next(agreement.kind().referenceFormat(), code -> this.agreements.existsByReference(code.value()))
			.value();
		AgreementEntity entity = this.agreements.save(new AgreementEntity(reference, agreement.kind(),
				agreement.offerId(), agreement.offerVersion(), agreement.payerCustomerId(),
				agreement.recipientCustomerId(), agreement.businessAccountId(), agreement.policyKey(),
				agreement.serviceTimeZone(), holidayRule, agreement.agreedPrice(),
				this.currencies.require(agreement.agreedPrice().currency()), inForce, serviceLocation, jobDetails));
		UUID marketId = MarketScope.require();
		this.history.recordTransition(StatusChange.created(SchedulingRecords.AGREEMENT, entity.id(), marketId,
				entity.getStatus(), "CREATE", acceptedBy, source, null, now));
		ScheduleEntity first = new ScheduleEntity(entity.id(), 1, agreement.schedule());
		first.takeEffect(now);
		this.schedules.save(first);
		this.events.publishEvent(
				new AgreementCreated(UuidV7.next(), marketId, entity.id(), entity.getOfferId(), entity.getKind()));
		this.generator.generate(entity, acceptedBy, source, null);
		return view(entity);
	}

	private void requireSameTerms(AgreementEntity existing, NewAgreement asked) {
		ScheduleEntity first = this.schedules.findByAgreementIdOrderByNumber(existing.id()).getFirst();
		String difference = null;
		if (existing.getOfferVersion() != asked.offerVersion()) {
			difference = "offer version";
		}
		else if (existing.getKind() != asked.kind()) {
			difference = "kind";
		}
		else if (!existing.getPayerCustomerId().equals(asked.payerCustomerId())
				|| !existing.getRecipientCustomerId().equals(asked.recipientCustomerId())
				|| !Objects.equals(existing.getBusinessAccountId(), asked.businessAccountId())) {
			difference = "party";
		}
		else if (!existing.getPolicyKey().equals(asked.policyKey())) {
			difference = "policy key";
		}
		else if (!existing.getTimeZone().equals(asked.serviceTimeZone())) {
			difference = "time zone";
		}
		else if (!existing.getAgreedPrice().equals(asked.agreedPrice())) {
			difference = "agreed price";
		}
		else if (asked.holidayRule() != null && existing.getHolidayRule() != asked.holidayRule()) {
			difference = "holiday rule";
		}
		else if (first.getNumber() != 1 || !first.rule().equals(asked.schedule())) {
			difference = "schedule";
		}
		else if (!ServiceLocations.same(existing.serviceLocation().orElse(null), asked.serviceLocation())) {
			difference = "service location";
		}
		else if (!JobDetails.same(existing.jobDetails().orElse(null), asked.jobDetails())) {
			difference = "job details";
		}
		if (difference != null) {
			throw new OfferAlreadyAgreedException(asked.offerId(), existing.id(), difference);
		}
	}

	/**
	 * An agreement.
	 * @throws AgreementNotFoundException if the current market has none with this ID
	 */
	@Transactional(readOnly = true)
	public AgreementView get(UUID agreementId) {
		return view(agreement(agreementId));
	}

	/**
	 * An agreement's service-location snapshot (Plan P1.SL): the map pin, coverage zone, time zone
	 * and address the agreement was made with. Personal data: see {@link ServiceLocationView}.
	 * @return the snapshot, or empty if the agreement's service location is unknown (an agreement
	 * made before the snapshot existed, or without one); assignment then answers
	 * {@code service_location_unknown}
	 * @throws AgreementNotFoundException if the current market has no agreement with this ID
	 */
	@Transactional(readOnly = true)
	public Optional<ServiceLocationView> serviceLocation(UUID agreementId) {
		MarketScope.require();
		AgreementEntity agreement = this.agreements.findById(agreementId)
			.orElseThrow(() -> new AgreementNotFoundException(agreementId));
		return agreement.serviceLocation()
			.map(snapshot -> ServiceLocations.view(agreement.id(), agreement.getTimeZone(), snapshot));
	}

	/**
	 * The service-location snapshots of several agreements at once, for lists such as assignment's
	 * queue. An agreement of another market, one that does not exist and one whose service location
	 * is unknown are all simply absent from the result.
	 * @return the snapshots by agreement ID
	 */
	@Transactional(readOnly = true)
	public Map<UUID, ServiceLocationView> serviceLocations(Collection<UUID> agreementIds) {
		MarketScope.require();
		Map<UUID, ServiceLocationView> found = new HashMap<>();
		for (AgreementEntity agreement : this.agreements.findAllById(Set.copyOf(agreementIds))) {
			agreement.serviceLocation()
				.ifPresent(snapshot -> found.put(agreement.id(),
						ServiceLocations.view(agreement.id(), agreement.getTimeZone(), snapshot)));
		}
		return Map.copyOf(found);
	}

	/**
	 * What service an agreement is for (Plan P1.SL2): the service, variant and risk-tier codes it
	 * was made with. Not personal data; see {@link AgreedServiceView}.
	 * @return the snapshot, or empty if the agreement's job details are unknown (an agreement made
	 * before the snapshot existed, or without one)
	 * @throws AgreementNotFoundException if the current market has no agreement with this ID
	 */
	@Transactional(readOnly = true)
	public Optional<AgreedServiceView> agreedService(UUID agreementId) {
		MarketScope.require();
		AgreementEntity agreement = this.agreements.findById(agreementId)
			.orElseThrow(() -> new AgreementNotFoundException(agreementId));
		return agreement.jobDetails().map(snapshot -> JobDetails.agreedService(agreement.id(), snapshot));
	}

	/**
	 * What service each of several agreements is for, for lists such as assignment's queue. An
	 * agreement of another market, one that does not exist and one whose job details are unknown
	 * are all simply absent from the result.
	 * @return the snapshots by agreement ID
	 */
	@Transactional(readOnly = true)
	public Map<UUID, AgreedServiceView> agreedServices(Collection<UUID> agreementIds) {
		MarketScope.require();
		Map<UUID, AgreedServiceView> found = new HashMap<>();
		for (AgreementEntity agreement : this.agreements.findAllById(Set.copyOf(agreementIds))) {
			agreement.jobDetails()
				.ifPresent(snapshot -> found.put(agreement.id(), JobDetails.agreedService(agreement.id(), snapshot)));
		}
		return Map.copyOf(found);
	}

	/**
	 * An agreement's job card (Plan P1.SL2): the recipient's first name and the customer's notes it
	 * was made with. <b>Personal data</b>: read it only to show an assigned provider their job
	 * details inside the window assignment.yaml allows, never for an offer; see
	 * {@link JobCardView}.
	 * @return the job card, or empty if the agreement's job details are unknown; a job card whose
	 * first name and notes are both absent if booking passed neither
	 * @throws AgreementNotFoundException if the current market has no agreement with this ID
	 */
	@Transactional(readOnly = true)
	public Optional<JobCardView> jobCard(UUID agreementId) {
		MarketScope.require();
		AgreementEntity agreement = this.agreements.findById(agreementId)
			.orElseThrow(() -> new AgreementNotFoundException(agreementId));
		return agreement.jobDetails().map(snapshot -> JobDetails.jobCard(agreement.id(), snapshot));
	}

	/**
	 * The job cards of several agreements at once, for a provider's list of jobs whose details are
	 * released. Personal data, as {@link #jobCard}. An agreement of another market, one that does
	 * not exist and one whose job details are unknown are all simply absent from the result.
	 * @return the job cards by agreement ID
	 */
	@Transactional(readOnly = true)
	public Map<UUID, JobCardView> jobCards(Collection<UUID> agreementIds) {
		MarketScope.require();
		Map<UUID, JobCardView> found = new HashMap<>();
		for (AgreementEntity agreement : this.agreements.findAllById(Set.copyOf(agreementIds))) {
			agreement.jobDetails()
				.ifPresent(snapshot -> found.put(agreement.id(), JobDetails.jobCard(agreement.id(), snapshot)));
		}
		return Map.copyOf(found);
	}

	/** The agreement created from an offer, if any. */
	@Transactional(readOnly = true)
	public Optional<AgreementView> findByOfferId(UUID offerId) {
		MarketScope.require();
		return this.agreements.findByOfferId(offerId).map(this::view);
	}

	/** Every version of an agreement's schedule, proposed ones included, by number. */
	@Transactional(readOnly = true)
	public List<ScheduleView> schedules(UUID agreementId) {
		agreement(agreementId);
		return this.schedules.findByAgreementIdOrderByNumber(agreementId)
			.stream()
			.map(SchedulingViews::schedule)
			.toList();
	}

	/** An agreement's occurrences, in every status, by start. */
	@Transactional(readOnly = true)
	public List<OccurrenceView> occurrences(UUID agreementId) {
		agreement(agreementId);
		Instant now = this.clock.instant();
		return this.occurrences.findByAgreementIdOrderByStartsAtAscIdAsc(agreementId)
			.stream()
			.map(occurrence -> SchedulingViews.occurrence(occurrence, now, this.properties.lockWindow()))
			.toList();
	}

	/**
	 * An occurrence.
	 * @throws OccurrenceNotFoundException if the current market has none with this ID
	 */
	@Transactional(readOnly = true)
	public OccurrenceView occurrence(UUID occurrenceId) {
		return SchedulingViews.occurrence(occurrenceEntity(occurrenceId), this.clock.instant(),
				this.properties.lockWindow());
	}

	/**
	 * Applies an event of the agreement's transition table ({@link AgreementEvent}), with its
	 * status history and an {@link AgreementStatusChanged} event. Cancelling also cancels the
	 * agreement's open future occurrences; cancelling or completing stops rolling generation.
	 * @param source the channel, for example {@code admin-console}
	 * @param reason why, shown in the timeline (never personal data)
	 * @throws com.homeservice.api.shared.statemachine.TransitionRejectedException if the table
	 * rejects the event
	 * @throws NotAgreementPartyException if a customer other than the payer acts (giving notice)
	 */
	@Transactional
	public AgreementView transition(UUID agreementId, AgreementEvent event, Actor actor, String source,
			@Nullable String reason) {
		AgreementEntity agreement = agreement(agreementId);
		apply(agreement, event, actor, source, reason);
		return view(agreement);
	}

	/**
	 * Puts a recurring plan's visits on hold for an unpaid cycle, moves the hold, or releases it
	 * (Design §6.3: "When a cycle stays unpaid past the grace period, visits pause"; Plan P1.R1).
	 * Billing's entry point, whenever one of the plan's cycle invoices becomes overdue or stops being
	 * overdue; it passes the first local date of the earliest cycle still overdue, or {@code null}.
	 * <ul>
	 * <li>A visit from {@code from} on that has not started, is still scheduled (no provider has
	 * confirmed it) and starts after the lock window is SKIPPED through the occurrence table, with
	 * the reason {@value #UNPAID_HOLD}, whatever its locks. It keeps its row and its slot, marked as
	 * held. A rescheduled visit (no slot) is held the same way. Assignment ends the work of a
	 * skipped visit and tells its provider.</li>
	 * <li>A provider-confirmed open visit from {@code from} on, or one inside the lock window, goes
	 * ahead: it is left as it is and reported for operations in
	 * {@link OccurrencesGenerated#keptLocked()}, as a pause does. The held ones are in
	 * {@link OccurrencesGenerated#cancelled()}.</li>
	 * <li>While the hold lasts, rolling generation makes no visit on or after {@code from}, and a
	 * reschedule into the held dates is refused.</li>
	 * <li>When the hold is released, or moves to a later date, the held visits no longer covered that
	 * start after the lock window are RESTORED to scheduled, the same rows, and generation then
	 * makes only the slots that are really free (never generated while the hold lasted). A held
	 * visit whose time passed, or that starts inside the lock window, stays skipped and marked held
	 * (so no unstaffed visit comes back at the last minute). A visit that a customer or a pause
	 * skipped is never restored (the restore row's guard, {@code held-unpaid}).</li>
	 * <li>A slot of the dates no longer held whose time passed while the hold lasted, and which so
	 * was never generated, gets its visit now, already skipped and marked held (Plan P1.R1-3): the
	 * hold took it away like the visits it skipped.</li>
	 * <li>The hold covers dates, not cycles: every visit from {@code from} on, in whichever
	 * cycle.</li>
	 * </ul>
	 * The agreement's status does not change (Design §8.5: an overdue invoice is a badge,
	 * and "an active plan with an overdue invoice" is a combination the statuses must allow); a
	 * customer's pause and the hold are independent.
	 * <p>
	 * Conflicts: like generation and change requests, this relies on the agreement's and the
	 * occurrences' optimistic versions and takes no row lock of its own. A concurrent change of the
	 * agreement (a change request applied, a generation run, a status change) makes one of the two
	 * transactions fail at commit. When this one fails, billing's listener is retried, and it works
	 * the hold out again from the invoices as they are then. The caller's own lock comes first:
	 * billing locks the plan's billing schedule. Setting the hold the plan already has changes
	 * nothing. An ended agreement is left as it is.
	 * <p>
	 * Which visits pause: decided by the owner, 2027-01-01 (PR #128, open question 1): every visit
	 * from the overdue cycle's first day on, except those already inside the lock window or provider
	 * confirmed. No provider compensation: free cancellation ends 24 hours before a visit (D7).
	 * <p>
	 * Paid visits missed during the hold: decided by the owner, 2027-01-01 (PR #128, open question
	 * 2): when the hold ends, the customer gets service credit at the plan's per-visit price for each
	 * paid visit the hold took away. Such a visit stays skipped and marked held, with the time the
	 * hold skipped it ({@link OccurrenceView#heldUnpaidAt()}; for a slot never generated, when the
	 * hold stopped covering it); billing works out which of them were paid for and promotions
	 * grants the credit (Plan P1.R1-3).
	 * @param from the first local date on hold, in the service location's time zone; {@code null} to
	 * release the hold
	 * @param actor the system (billing is the only caller)
	 * @throws AgreementNotFoundException if the current market has no such agreement
	 * @throws IllegalArgumentException if the agreement is not a recurring plan (a placement's unpaid
	 * month is Plan P1.P1's), or the actor is not the system
	 */
	@Transactional
	public AgreementView setUnpaidHold(UUID agreementId, @Nullable LocalDate from, Actor actor, String source) {
		if (actor.type() != ActorType.SYSTEM) {
			throw new IllegalArgumentException("Only the system puts a plan's visits on hold for an unpaid cycle");
		}
		AgreementEntity agreement = agreement(agreementId);
		if (agreement.getKind() != AgreementKind.RECURRING_PLAN) {
			throw new IllegalArgumentException("Only a recurring plan's visits are held for an unpaid cycle");
		}
		if (agreement.getStatus().isTerminal() || Objects.equals(from, agreement.getUnpaidHoldFrom())) {
			return view(agreement);
		}
		LocalDate before = agreement.getUnpaidHoldFrom();
		agreement.holdUnpaidFrom(from);
		Instant now = this.clock.instant();
		ZoneId zone = agreement.getTimeZone();
		if (before != null && (from == null || from.isAfter(before))) {
			// The dates no longer held: their slots that passed while held were never generated.
			Instant stillHeld = (from == null) ? now : from.atStartOfDay(zone).toInstant();
			Instant heldUntil = stillHeld.isBefore(now) ? stillHeld : now;
			this.generator.holdPassedSlots(agreement, before.atStartOfDay(zone).toInstant(), heldUntil, actor, source);
		}
		List<UUID> held = new ArrayList<>();
		List<UUID> kept = new ArrayList<>();
		for (OccurrenceEntity occurrence : this.occurrences
			.findByAgreementIdAndStartsAtGreaterThanEqualOrderByStartsAtAscIdAsc(agreementId, now)) {
			if (!occurrence.getStartsAt().isAfter(now)) {
				continue;
			}
			boolean covered = UnpaidHold.covers(from, occurrence.getStartsAt(), zone);
			if (covered && occurrence.getStatus().isOpen()) {
				if (UnpaidHold.holds(occurrence, now, this.properties.lockWindow())) {
					this.occurrenceTransitions.apply(occurrence, OccurrenceEvent.SKIP, actor, source, UNPAID_HOLD, null);
					occurrence.holdUnpaid(now);
					held.add(occurrence.id());
				}
				else {
					kept.add(occurrence.id());
				}
			}
			else if (!covered && UnpaidHold.restores(occurrence, now, this.properties.lockWindow())) {
				this.occurrenceTransitions.apply(occurrence, OccurrenceEvent.RESTORE,
						OccurrenceLifecycle.Context.restoring(occurrence), actor, source, UNPAID_HOLD_RELEASED, null);
				occurrence.releaseUnpaidHold();
			}
		}
		if (!held.isEmpty() || !kept.isEmpty()) {
			this.events.publishEvent(new OccurrencesGenerated(UuidV7.next(), MarketScope.require(), agreementId,
					List.of(), List.of(), held, kept, List.of()));
		}
		// Makes the free slots before the (new) hold, or all of them once released.
		this.generator.generate(agreement, actor, source, null);
		return view(agreement);
	}

	/**
	 * Applies one event of the agreement table, with its history, its side effects and the event.
	 * Every agreement status change goes through here.
	 */
	@Transactional
	TransitionResult<AgreementStatus, AgreementEvent> apply(AgreementEntity agreement, AgreementEvent event,
			Actor actor, String source, @Nullable String reason) {
		UUID agreementId = agreement.id();
		TransitionResult<AgreementStatus, AgreementEvent> result = AgreementLifecycle.TABLE.apply(agreement.getStatus(),
				event, actor, new AgreementLifecycle.Context(agreement.getKind()));
		// The table decides which actor types may act; of customers, only the payer.
		if (actor.type() == ActorType.CUSTOMER && !actor.id().equals(agreement.getPayerCustomerId().toString())) {
			throw new NotAgreementPartyException(actor.id(), agreementId);
		}
		agreement.moveTo(result.to());
		UUID marketId = MarketScope.require();
		Instant now = this.clock.instant();
		this.history.recordTransition(SchedulingRecords.AGREEMENT, agreementId, marketId, result, source, reason, now);
		for (SideEffect sideEffect : result.sideEffects()) {
			if (sideEffect.equals(AgreementLifecycle.CANCEL_FUTURE_OCCURRENCES)) {
				endOccurrences(agreement, event, actor, source, now);
			}
			else if (sideEffect.equals(AgreementLifecycle.STOP_GENERATION)) {
				agreement.stopGeneration();
			}
			else {
				throw new IllegalStateException("Unknown side effect " + sideEffect);
			}
		}
		this.events.publishEvent(
				new AgreementStatusChanged(UuidV7.next(), marketId, agreementId, result.from(), result.to(), event));
		return result;
	}

	/**
	 * Cancels the agreement's future occurrences that have no lock reason, inside the lock window
	 * too: the window guards customers' changes, not the end of the agreement. An occurrence with
	 * a lock reason (assigned, notified, invoiced) or past scheduled stays and is reported (see
	 * {@link AgreementLifecycle}, owner question 5).
	 */
	private void endOccurrences(AgreementEntity agreement, AgreementEvent event, Actor actor, String source,
			Instant now) {
		String reason = (event == AgreementEvent.COMPLETE) ? "agreement-completed" : "agreement-cancelled";
		List<UUID> cancelled = new ArrayList<>();
		List<UUID> keptLocked = new ArrayList<>();
		for (OccurrenceEntity occurrence : this.occurrences
			.findByAgreementIdAndStatusInAndStartsAtGreaterThanEqualOrderByStartsAtAscIdAsc(agreement.id(),
					List.copyOf(OccurrenceStatus.openStatuses()), now)) {
			if (!occurrence.getLocks().isEmpty() || occurrence.getStatus() != OccurrenceStatus.SCHEDULED) {
				keptLocked.add(occurrence.id());
			}
			else {
				this.occurrenceTransitions.apply(occurrence, OccurrenceEvent.CANCEL, actor, source, reason, null);
				cancelled.add(occurrence.id());
			}
		}
		if (!cancelled.isEmpty() || !keptLocked.isEmpty()) {
			this.events.publishEvent(new OccurrencesGenerated(UuidV7.next(), MarketScope.require(), agreement.id(),
					List.of(), List.of(), cancelled, keptLocked, List.of()));
		}
	}

	/**
	 * Locks an occurrence against plan regeneration for a reason (an assignment, a notification,
	 * an invoice). Locking twice for the same reason changes nothing.
	 * @throws OccurrenceNotFoundException if the current market has none with this ID
	 */
	@Transactional
	public OccurrenceView lock(UUID occurrenceId, LockReason reason) {
		OccurrenceEntity occurrence = occurrenceEntity(occurrenceId);
		occurrence.lock(reason);
		return SchedulingViews.occurrence(occurrence, this.clock.instant(), this.properties.lockWindow());
	}

	/**
	 * Removes one lock, for example when an assignment is released. The lock window still applies.
	 * @throws OccurrenceNotFoundException if the current market has none with this ID
	 */
	@Transactional
	public OccurrenceView unlock(UUID occurrenceId, LockReason reason) {
		OccurrenceEntity occurrence = occurrenceEntity(occurrenceId);
		occurrence.unlock(reason);
		return SchedulingViews.occurrence(occurrence, this.clock.instant(), this.properties.lockWindow());
	}

	/**
	 * Locks an occurrence's row for a staffing decision in the caller's transaction (assignment's
	 * lock-order step 5) and reads it again under that lock: its status, times and locks as they
	 * are now, not as the persistence context last saw them. A change of the occurrence by another
	 * transaction (a cancellation, a start, a reschedule) then waits for the caller's commit, and
	 * the caller's decision on the status it returns stands until then.
	 * @throws OccurrenceNotFoundException if the current market has none with this ID
	 * @throws org.springframework.transaction.IllegalTransactionStateException without a
	 * transaction: the lock would end at once
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public OccurrenceView lockForStaffing(UUID occurrenceId) {
		OccurrenceEntity occurrence = occurrenceEntity(occurrenceId);
		this.entityManager.refresh(occurrence, LockModeType.PESSIMISTIC_WRITE);
		return SchedulingViews.occurrence(occurrence, this.clock.instant(), this.properties.lockWindow());
	}

	/**
	 * Sets or clears the {@link LockReason#ASSIGNED} lock of an occurrence the caller locked with
	 * {@link #lockForStaffing}, and writes it to the database at once (flushed), so the caller's
	 * later writes in its transaction, such as an AuditLog append, never wait behind it. Setting a
	 * lock that is there, or clearing one that is not, changes nothing.
	 * @throws OccurrenceNotFoundException if the current market has none with this ID
	 * @throws org.springframework.transaction.IllegalTransactionStateException without a transaction
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public OccurrenceView markAssigned(UUID occurrenceId, boolean assigned) {
		OccurrenceEntity occurrence = occurrenceEntity(occurrenceId);
		if (assigned) {
			occurrence.lock(LockReason.ASSIGNED);
		}
		else {
			occurrence.unlock(LockReason.ASSIGNED);
		}
		this.entityManager.flush();
		return SchedulingViews.occurrence(occurrence, this.clock.instant(), this.properties.lockWindow());
	}

	/** An agreement's status history, from its creation. */
	@Transactional(readOnly = true)
	public List<StatusHistoryEntry> history(UUID agreementId) {
		agreement(agreementId);
		return this.history.timeline(MarketScope.require(), SchedulingRecords.AGREEMENT, agreementId);
	}

	/** An occurrence's status history, from its creation. */
	@Transactional(readOnly = true)
	public List<StatusHistoryEntry> occurrenceHistory(UUID occurrenceId) {
		occurrenceEntity(occurrenceId);
		return this.history.timeline(MarketScope.require(), SchedulingRecords.OCCURRENCE, occurrenceId);
	}

	/** Runs rolling generation for an open agreement; the generation timer's work. */
	@Transactional
	void generate(UUID agreementId, Actor actor, String source) {
		this.generator.generate(agreement(agreementId), actor, source, null);
	}

	AgreementEntity agreement(UUID agreementId) {
		MarketScope.require();
		return this.agreements.findWithPoliciesById(agreementId)
			.orElseThrow(() -> new AgreementNotFoundException(agreementId));
	}

	/**
	 * Raises the agreement's version at commit, though nothing else of it changes: a change request
	 * applied to it then conflicts with a concurrent unpaid hold ({@link #setUnpaidHold}), which
	 * also changes the agreement, so one of the two transactions fails at commit instead of leaving
	 * an unheld visit inside the held dates.
	 */
	void touch(AgreementEntity agreement) {
		this.entityManager.lock(agreement, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
	}

	OccurrenceEntity occurrenceEntity(UUID occurrenceId) {
		MarketScope.require();
		return this.occurrences.findById(occurrenceId).orElseThrow(() -> new OccurrenceNotFoundException(occurrenceId));
	}

	AgreementView view(AgreementEntity agreement) {
		return SchedulingViews.agreement(agreement, this.schedules.findByAgreementIdOrderByNumber(agreement.id()),
				this.clock.instant());
	}

}
