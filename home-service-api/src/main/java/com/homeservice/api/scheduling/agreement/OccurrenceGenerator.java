package com.homeservice.api.scheduling.agreement;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.markets.BusinessCalendarService;
import com.homeservice.api.scheduling.persistence.AgreementEntity;
import com.homeservice.api.scheduling.persistence.ChangeRequestEntity;
import com.homeservice.api.scheduling.persistence.ChangeRequestRepository;
import com.homeservice.api.scheduling.persistence.OccurrenceEntity;
import com.homeservice.api.scheduling.persistence.OccurrenceRepository;
import com.homeservice.api.scheduling.persistence.ScheduleEntity;
import com.homeservice.api.scheduling.persistence.ScheduleRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.timers.TimerRequest;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Rolling generation (Design §15.7): makes an agreement's occurrences match its schedule from now
 * to the horizon, and schedules the next run with a durable timer (P0.10).
 * <p>
 * A run is idempotent and changes only what it may:
 * <ul>
 * <li>a wanted slot without an occurrence gets one (the unique key on agreement and slot is the
 * last guard against a duplicate);</li>
 * <li>a slot that has an occurrence in any status is not generated again, so a skipped, cancelled
 * or rescheduled visit does not come back;</li>
 * <li>an <b>unlocked</b> scheduled occurrence whose slot the schedule no longer wants is cancelled
 * and gives up its slot, and one whose times changed is retimed;</li>
 * <li>a <b>locked</b> one (see {@link OccurrenceEntity#isLockedAt}) is left exactly as it is, and
 * reported in {@link OccurrencesGenerated#keptLocked()} for operations;</li>
 * <li>past occurrences are never touched;</li>
 * <li>a recurring plan's slot on hold for an unpaid cycle ({@link AgreementService#setUnpaidHold})
 * gets no occurrence while the hold lasts.</li>
 * </ul>
 * Each run counts itself on the agreement (which also makes two concurrent runs conflict on its
 * version) and names its timer with that number, so a timer that a later run superseded does
 * nothing when it fires.
 */
@Component
class OccurrenceGenerator {

	/** The timer action of the next run. */
	static final String ACTION = "scheduling.agreement.generate";

	/** The timer payload key naming the run a timer was scheduled by. */
	static final String GENERATION = "generation";

	private final ScheduleRepository schedules;

	private final OccurrenceRepository occurrences;

	private final ChangeRequestRepository changeRequests;

	private final BusinessCalendarService calendar;

	private final OccurrenceTransitions transitions;

	private final Timers timers;

	private final ApplicationEventPublisher events;

	private final SchedulingProperties properties;

	private final Clock clock;

	OccurrenceGenerator(ScheduleRepository schedules, OccurrenceRepository occurrences,
			ChangeRequestRepository changeRequests, BusinessCalendarService calendar, OccurrenceTransitions transitions,
			Timers timers, ApplicationEventPublisher events, SchedulingProperties properties, Clock clock) {
		this.schedules = schedules;
		this.occurrences = occurrences;
		this.changeRequests = changeRequests;
		this.calendar = calendar;
		this.transitions = transitions;
		this.timers = timers;
		this.events = events;
		this.properties = properties;
		this.clock = clock;
	}

	/** What a run changed, and what it left for operations. */
	record Result(List<UUID> created, List<UUID> retimed, List<UUID> cancelled, List<UUID> keptLocked,
			List<Instant> dropped) {

		boolean changedAnything() {
			return !this.created.isEmpty() || !this.retimed.isEmpty() || !this.cancelled.isEmpty()
					|| !this.keptLocked.isEmpty() || !this.dropped.isEmpty();
		}

	}

	/**
	 * Runs generation for an open agreement, in the caller's transaction.
	 * <p>
	 * Slots are planned from a little before now (the holiday move reach), so a visit moved off a
	 * holiday whose own slot is past is still matched to its slot; but nothing that starts before
	 * now is created or changed. Occurrences that stay where they are (locked ones, rescheduled
	 * ones) hold their day against holiday moves, and their start against regular slots: a slot
	 * planned at such a start is not generated (an unlocked occurrence that would move there is
	 * cancelled), and is reported in {@code dropped} with the occurrence in {@code keptLocked}. Two
	 * open visits of one agreement never start at once (the database refuses it too), so the run
	 * never fails on it. An open future occurrence whose own slot is now planned in the past (its
	 * holiday was removed) stays where it is and holds its start too. A reschedule cannot take a
	 * planned start (it is refused), so a slot gives way only after a calendar change, or to a
	 * locked visit a plan change would move onto.
	 * <p>
	 * A <b>one-time order</b> has one visit (Design §4.3): a rescheduled visit, which has no slot,
	 * is the order's visit. When a scope change plans a new visit, the rescheduled one is cancelled,
	 * or the new one is not made if the rescheduled one is locked (the scope change refuses that
	 * case before it gets here). A scope change back to the slot the visit was rescheduled from
	 * gives the rescheduled visit the new times.
	 * <p>
	 * OPEN-QUESTION (https://github.com/zekariass/home-service/pull/31, owner question 9): a
	 * holiday entered after a visit was generated changes it only while it is unlocked; a locked one
	 * (assigned, notified) is kept and reported, never moved or skipped with a notification.
	 * @param actor who caused the run (the system for the rolling horizon, the applier of a scope
	 * change or a pause, whoever accepted the offer)
	 * @param changeRequestId the scope change or pause being applied, if any
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Result generate(AgreementEntity agreement, Actor actor, String source, @Nullable UUID changeRequestId) {
		if (agreement.getStatus().isTerminal()) {
			throw new IllegalStateException("Agreement " + agreement.id() + " is " + agreement.getStatus());
		}
		Instant now = this.clock.instant();
		ZoneId zone = agreement.getTimeZone();
		Duration lockWindow = this.properties.lockWindow();
		int moveDays = this.properties.holidayMoveDays();
		Instant planFrom = now.minus(Duration.ofDays(moveDays + 1L));
		Instant previousUntil = agreement.getGeneratedUntil();
		List<OccurrencePlanner.Span> spans = spans(agreement.id());
		List<OccurrencePlanner.Pause> pauses = pauses(agreement.id());
		Predicate<LocalDate> isHoliday = this.calendar.calendar()::isHoliday;

		Map<LocalDateTime, OccurrenceEntity> bySlot = new HashMap<>();
		List<OccurrenceEntity> rescheduled = new ArrayList<>();
		Instant until = now.plus(this.properties.horizon());
		for (OccurrenceEntity existing : this.occurrences
			.findByAgreementIdAndStartsAtGreaterThanEqualOrderByStartsAtAscIdAsc(agreement.id(), planFrom)) {
			LocalDateTime slot = existing.getSlot();
			if (slot == null) {
				if (existing.getStatus().isOpen() && !existing.getStartsAt().isBefore(now)) {
					rescheduled.add(existing);
				}
				continue;
			}
			Instant slotStart = OccurrencePlanner.at(slot, zone);
			if (!slotStart.isBefore(planFrom)) {
				bySlot.put(slot, existing);
				// Never judge a slot generated earlier against a shorter window than it was made in.
				if (!slotStart.isBefore(until)) {
					until = slotStart.plusNanos(1);
				}
			}
		}
		Set<LocalDateTime> existingSlots = Set.copyOf(bySlot.keySet());

		// The days held by occurrences that stay where they are, and the slot each belongs to.
		Map<LocalDate, List<Optional<LocalDateTime>>> kept = new HashMap<>();
		for (OccurrenceEntity existing : bySlot.values()) {
			if (existing.getStatus().isOpen() && !existing.getStartsAt().isBefore(now)
					&& existing.isLockedAt(now, lockWindow)) {
				kept.computeIfAbsent(localDate(existing, zone), date -> new ArrayList<>())
					.add(Optional.ofNullable(existing.getSlot()));
			}
		}
		for (OccurrenceEntity existing : rescheduled) {
			kept.computeIfAbsent(localDate(existing, zone), date -> new ArrayList<>()).add(Optional.empty());
		}
		BiPredicate<LocalDate, LocalDateTime> takenByOther = (date, slot) -> kept.getOrDefault(date, List.of())
			.stream()
			.anyMatch(owner -> !owner.equals(Optional.of(slot)));

		// The starts held by open occurrences that stay where they are: a planned slot at one of
		// them gives way (two open visits of one agreement never start at once). A one-time order's
		// unlocked rescheduled visit does not stay: a new visit replaces it.
		boolean oneTime = agreement.getKind() == AgreementKind.ONE_TIME_ORDER;
		Map<Instant, OccurrenceEntity> staying = new HashMap<>();
		for (OccurrenceEntity existing : bySlot.values()) {
			if (existing.getStatus().isOpen() && !existing.getStartsAt().isBefore(now)
					&& existing.isLockedAt(now, lockWindow)) {
				staying.put(existing.getStartsAt(), existing);
			}
		}
		for (OccurrenceEntity existing : rescheduled) {
			if (!oneTime || existing.isLockedAt(now, lockWindow)) {
				staying.put(existing.getStartsAt(), existing);
			}
		}

		OccurrencePlanner.Plan plan = OccurrencePlanner.plan(spans, zone, planFrom, until, isHoliday,
				agreement.getHolidayRule(), pauses, moveDays, takenByOther);
		// An open future occurrence whose slot is now planned in the past (its holiday was removed,
		// or an earlier day freed up) is not changed, so it stays where it is and holds its start.
		for (OccurrencePlanner.Planned planned : plan.planned()) {
			OccurrenceEntity existing = bySlot.get(planned.slot());
			if (planned.startsAt().isBefore(now) && existing != null && existing.getStatus().isOpen()
					&& !existing.getStartsAt().isBefore(now)) {
				staying.putIfAbsent(existing.getStartsAt(), existing);
			}
		}
		List<OccurrencePlanner.Planned> toCreate = new ArrayList<>();
		List<UUID> retimed = new ArrayList<>();
		List<UUID> cancelled = new ArrayList<>();
		Set<UUID> keptLocked = new LinkedHashSet<>();
		// Slots not generated because a staying occurrence holds their start, with that occurrence.
		Map<LocalDateTime, OccurrenceEntity> taken = new LinkedHashMap<>();
		// Slots given up by this run because a staying occurrence holds their new start.
		List<Instant> givenUp = new ArrayList<>();
		// Rescheduled visits whose own slot this run changes or removes.
		Set<UUID> changedOriginals = new HashSet<>();
		for (OccurrencePlanner.Planned planned : plan.planned()) {
			OccurrenceEntity existing = bySlot.remove(planned.slot());
			if (planned.startsAt().isBefore(now)) {
				continue;
			}
			OccurrenceEntity holder = staying.get(planned.startsAt());
			if (holder == existing) {
				holder = null;
			}
			if (existing == null) {
				if (holder != null) {
					taken.put(planned.slot(), holder);
				}
				else {
					toCreate.add(planned);
				}
				continue;
			}
			// An approved extension stays: the planned end plus what was added.
			Instant endsAt = planned.endsAt().plus(existing.getExtension());
			boolean timesDiffer = !existing.getStartsAt().equals(planned.startsAt()) || !existing.getEndsAt().equals(endsAt)
					|| existing.isOnPublicHoliday() != planned.onPublicHoliday();
			if (!existing.getStatus().isOpen() || existing.getStartsAt().isBefore(now)) {
				if (existing.getStatus() == OccurrenceStatus.RESCHEDULED && timesDiffer) {
					changedOriginals.add(existing.id());
				}
				if (oneTime && changeRequestId != null && existing.getStatus() == OccurrenceStatus.RESCHEDULED
						&& !existing.getScheduleId().equals(planned.scheduleId())) {
					// A scope change back to the slot the visit was rescheduled from: the
					// rescheduled visit takes the new times (it is the order's one visit).
					for (OccurrenceEntity visit : rescheduled) {
						replanRescheduled(visit, planned, now, lockWindow, retimed, keptLocked);
					}
				}
				continue;
			}
			if (existing.isLockedAt(now, lockWindow)) {
				if (timesDiffer) {
					keptLocked.add(existing.id());
				}
			}
			else if (holder != null) {
				// Its new start is held by an occurrence that stays: it gives way.
				this.transitions.apply(existing, OccurrenceEvent.CANCEL, actor, source, "slot-taken", changeRequestId);
				existing.releaseSlot();
				cancelled.add(existing.id());
				givenUp.add(planned.startsAt());
				keptLocked.add(holder.id());
			}
			else if (timesDiffer || !existing.getScheduleId().equals(planned.scheduleId())) {
				existing.retime(planned.scheduleId(), planned.startsAt(), endsAt, planned.onPublicHoliday());
				if (timesDiffer) {
					retimed.add(existing.id());
				}
			}
		}
		for (OccurrenceEntity unwanted : bySlot.values()) {
			if (unwanted.getStatus() == OccurrenceStatus.RESCHEDULED) {
				changedOriginals.add(unwanted.id());
			}
			if (!unwanted.getStatus().isOpen() || unwanted.getStartsAt().isBefore(now)) {
				continue;
			}
			if (unwanted.isLockedAt(now, lockWindow)) {
				keptLocked.add(unwanted.id());
			}
			else if (paused(Objects.requireNonNull(unwanted.getSlot()).toLocalDate(), pauses)) {
				// Skipped, not cancelled: it keeps its slot, so it never comes back.
				this.transitions.apply(unwanted, OccurrenceEvent.SKIP, actor, source, "paused", changeRequestId);
				cancelled.add(unwanted.id());
			}
			else {
				this.transitions.apply(unwanted, OccurrenceEvent.CANCEL, actor, source, "plan-changed", changeRequestId);
				unwanted.releaseSlot();
				cancelled.add(unwanted.id());
			}
		}
		if (oneTime) {
			if (!toCreate.isEmpty() && !rescheduled.isEmpty()) {
				boolean anyLocked = false;
				for (OccurrenceEntity visit : rescheduled) {
					if (visit.isLockedAt(now, lockWindow)) {
						keptLocked.add(visit.id());
						anyLocked = true;
					}
					else {
						this.transitions.apply(visit, OccurrenceEvent.CANCEL, actor, source, "plan-changed",
								changeRequestId);
						cancelled.add(visit.id());
					}
				}
				if (anyLocked) {
					toCreate.clear();
				}
			}
		}
		else if (changeRequestId != null) {
			// A plan's rescheduled visit stays where it is; it is reported when this change touches
			// it: the slot it was rescheduled from changed or went, or its day is paused.
			for (OccurrenceEntity visit : rescheduled) {
				if (changedOriginals.contains(visit.getReplacesOccurrenceId()) || paused(localDate(visit, zone), pauses)) {
					keptLocked.add(visit.id());
				}
			}
		}

		List<UUID> created = new ArrayList<>();
		LocalDate unpaidHoldFrom = agreement.getUnpaidHoldFrom();
		for (OccurrencePlanner.Planned planned : toCreate) {
			if (UnpaidHold.covers(unpaidHoldFrom, planned.startsAt(), zone)) {
				// On hold for an unpaid cycle: made by the run that releases the hold, if still ahead.
				continue;
			}
			OccurrenceEntity occurrence = this.occurrences.save(new OccurrenceEntity(agreement.id(), planned.scheduleId(),
					planned.slot(), planned.startsAt(), planned.endsAt(), zone, planned.onPublicHoliday(), null));
			this.transitions.recordCreated(occurrence, "GENERATE", actor, source, null);
			created.add(occurrence.id());
		}
		// A slot never generated (no free day for its move, or its start held by an occurrence that
		// stays) is reported by the run that first plans it, or by a run applying a change request;
		// a slot this run gave up is always reported.
		Predicate<Instant> report = start -> !start.isBefore(now)
				&& (changeRequestId != null || previousUntil == null || !start.isBefore(previousUntil));
		List<Instant> dropped = new ArrayList<>();
		for (LocalDateTime slot : plan.dropped()) {
			Instant start = OccurrencePlanner.at(slot, zone);
			if (!existingSlots.contains(slot) && report.test(start)) {
				dropped.add(start);
			}
		}
		taken.forEach((slot, holder) -> {
			Instant start = OccurrencePlanner.at(slot, zone);
			if (report.test(start)) {
				dropped.add(start);
				keptLocked.add(holder.id());
			}
		});
		dropped.addAll(givenUp);
		dropped.sort(null);

		Instant next = OccurrencePlanner.hasSlotsAfter(spans, zone, until, agreement.getHolidayRule(), moveDays)
				? now.plus(this.properties.horizonRefreshInterval()) : null;
		agreement.recordGeneration(until, next);
		if (next != null) {
			this.timers.schedule(new TimerRequest(TimerTarget.of(SchedulingRecords.AGREEMENT, agreement.id()), ACTION,
					next, Map.of(GENERATION, Integer.toString(agreement.getGenerationNumber())),
					ACTION + ":" + agreement.id() + ":" + agreement.getGenerationNumber()));
		}
		Result result = new Result(created, retimed, cancelled, List.copyOf(keptLocked), dropped);
		if (result.changedAnything()) {
			this.events.publishEvent(new OccurrencesGenerated(UuidV7.next(), MarketScope.require(), agreement.id(),
					created, retimed, cancelled, result.keptLocked(), dropped));
		}
		return result;
	}

	/**
	 * Whether the agreement's schedule (every effective version, with its holidays, pauses and
	 * holiday rule) plans a visit starting at {@code start} that is not generated yet: generation
	 * would make it later. A slot that already has an occurrence, in any status, is never made
	 * again. Holiday moves are worked out without the days that occurrences staying where they are
	 * hold, so a moved visit is found where the plan alone puts it.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	boolean plansVisitAt(AgreementEntity agreement, Instant start) {
		ZoneId zone = agreement.getTimeZone();
		int moveDays = this.properties.holidayMoveDays();
		OccurrencePlanner.Plan plan = OccurrencePlanner.plan(spans(agreement.id()), zone,
				start.minus(Duration.ofDays(moveDays + 1L)), start.plus(Duration.ofDays(1)),
				this.calendar.calendar()::isHoliday, agreement.getHolidayRule(), pauses(agreement.id()), moveDays,
				OccurrencePlanner.NOTHING_TAKEN);
		return plan.planned()
			.stream()
			.anyMatch(planned -> planned.startsAt().equals(start)
					&& !this.occurrences.existsByAgreementIdAndSlot(agreement.id(), planned.slot()));
	}

	/**
	 * Records the visits that a recurring plan's unpaid hold took away without a row: the slots the
	 * schedule planned from {@code heldFrom} to {@code heldUntil} (both passed or ending now) that
	 * were never generated, because generation makes none while the hold lasts. Each gets its
	 * occurrence, at once SKIPPED with the reason {@value AgreementService#UNPAID_HOLD} and marked
	 * held since now, like the visits the hold skipped (Plan P1.R1-3: a paid one is credited). A slot
	 * that has an occurrence, in any status, is left alone. Not reported: they are past.
	 * @param heldFrom the start of the first local date the hold covered
	 * @param heldUntil the end of the dates it no longer covers, at the latest now
	 * @param actor the system, which releases the hold
	 * @return the occurrences made
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	List<UUID> holdPassedSlots(AgreementEntity agreement, Instant heldFrom, Instant heldUntil, Actor actor,
			String source) {
		Instant now = this.clock.instant();
		if (!heldFrom.isBefore(heldUntil) || heldUntil.isAfter(now)) {
			return List.of();
		}
		ZoneId zone = agreement.getTimeZone();
		int moveDays = this.properties.holidayMoveDays();
		OccurrencePlanner.Plan plan = OccurrencePlanner.plan(spans(agreement.id()), zone,
				heldFrom.minus(Duration.ofDays(moveDays + 1L)), heldUntil, this.calendar.calendar()::isHoliday,
				agreement.getHolidayRule(), pauses(agreement.id()), moveDays, OccurrencePlanner.NOTHING_TAKEN);
		List<UUID> made = new ArrayList<>();
		for (OccurrencePlanner.Planned planned : plan.planned()) {
			if (planned.startsAt().isBefore(heldFrom) || !planned.startsAt().isBefore(heldUntil)
					|| this.occurrences.existsByAgreementIdAndSlot(agreement.id(), planned.slot())) {
				continue;
			}
			OccurrenceEntity occurrence = this.occurrences.save(new OccurrenceEntity(agreement.id(), planned.scheduleId(),
					planned.slot(), planned.startsAt(), planned.endsAt(), zone, planned.onPublicHoliday(), null));
			this.transitions.recordCreated(occurrence, "GENERATE", actor, source, null);
			this.transitions.apply(occurrence, OccurrenceEvent.SKIP, actor, source, AgreementService.UNPAID_HOLD, null);
			occurrence.holdUnpaid(now);
			made.add(occurrence.id());
		}
		return made;
	}

	/** A one-time order's rescheduled visit takes the times a scope change planned, if unlocked. */
	private static void replanRescheduled(OccurrenceEntity visit, OccurrencePlanner.Planned planned, Instant now,
			Duration lockWindow, List<UUID> retimed, Set<UUID> keptLocked) {
		Instant endsAt = planned.endsAt().plus(visit.getExtension());
		boolean timesDiffer = !visit.getStartsAt().equals(planned.startsAt()) || !visit.getEndsAt().equals(endsAt)
				|| visit.isOnPublicHoliday() != planned.onPublicHoliday();
		if (visit.isLockedAt(now, lockWindow)) {
			if (timesDiffer) {
				keptLocked.add(visit.id());
			}
		}
		else {
			visit.retime(planned.scheduleId(), planned.startsAt(), endsAt, planned.onPublicHoliday());
			if (timesDiffer) {
				retimed.add(visit.id());
			}
		}
	}

	private static LocalDate localDate(OccurrenceEntity occurrence, ZoneId zone) {
		return occurrence.getStartsAt().atZone(zone).toLocalDate();
	}

	private static boolean paused(LocalDate date, List<OccurrencePlanner.Pause> pauses) {
		return pauses.stream().anyMatch(pause -> pause.covers(date));
	}

	private List<OccurrencePlanner.Span> spans(UUID agreementId) {
		return this.schedules.findByAgreementIdOrderByNumber(agreementId)
			.stream()
			.filter(ScheduleEntity::isEffective)
			.map(schedule -> new OccurrencePlanner.Span(schedule.id(), schedule.rule(),
					Objects.requireNonNull(schedule.getEffectiveFrom()), schedule.getEffectiveUntil()))
			.toList();
	}

	private List<OccurrencePlanner.Pause> pauses(UUID agreementId) {
		return this.changeRequests
			.findByAgreementIdAndKindAndStatus(agreementId, ChangeRequestKind.PAUSE, ChangeRequestStatus.APPLIED)
			.stream()
			.map(OccurrenceGenerator::pause)
			.toList();
	}

	static OccurrencePlanner.Pause pause(ChangeRequestEntity pause) {
		return new OccurrencePlanner.Pause(Objects.requireNonNull(pause.getPauseStartsOn()),
				Objects.requireNonNull(pause.getPauseEndsOn()));
	}

}
