package com.homeservice.api.scheduling.agreement;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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
 * <li>past occurrences are never touched.</li>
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

	/** A slot moved off a holiday starts at most this much after the slot itself. */
	private static final Duration MOVE_REACH = Duration.ofDays(OccurrencePlanner.MAX_MOVE_DAYS + 1);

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

	/** What a run changed. */
	record Result(List<UUID> created, List<UUID> retimed, List<UUID> cancelled, List<UUID> keptLocked) {

		boolean changedAnything() {
			return !this.created.isEmpty() || !this.retimed.isEmpty() || !this.cancelled.isEmpty()
					|| !this.keptLocked.isEmpty();
		}

	}

	/**
	 * Runs generation for an open agreement, in the caller's transaction.
	 * @param actor who caused the run (the system for the rolling horizon, the approver of a scope
	 * change)
	 * @param changeRequestId the scope change being applied, if any
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	Result generate(AgreementEntity agreement, Actor actor, String source, @Nullable UUID changeRequestId) {
		if (agreement.getStatus().isTerminal()) {
			throw new IllegalStateException("Agreement " + agreement.id() + " is " + agreement.getStatus());
		}
		Instant now = this.clock.instant();
		ZoneId zone = agreement.getTimeZone();
		Duration lockWindow = this.properties.lockWindow();
		List<OccurrencePlanner.Span> spans = spans(agreement.id());
		List<OccurrencePlanner.Pause> pauses = pauses(agreement.id());
		Predicate<LocalDate> isHoliday = this.calendar.calendar()::isHoliday;

		Map<LocalDateTime, OccurrenceEntity> bySlot = new HashMap<>();
		Instant until = now.plus(this.properties.horizon());
		for (OccurrenceEntity existing : this.occurrences
			.findByAgreementIdAndStartsAtGreaterThanEqualOrderByStartsAtAscIdAsc(agreement.id(), now.minus(MOVE_REACH))) {
			LocalDateTime slot = existing.getSlot();
			if (slot == null) {
				continue;
			}
			Instant slotStart = OccurrencePlanner.at(slot, zone);
			if (!slotStart.isBefore(now)) {
				bySlot.put(slot, existing);
				// Never judge a slot generated earlier against a shorter window than it was made in.
				if (!slotStart.isBefore(until)) {
					until = slotStart.plusNanos(1);
				}
			}
		}

		List<UUID> created = new ArrayList<>();
		List<UUID> retimed = new ArrayList<>();
		List<UUID> cancelled = new ArrayList<>();
		List<UUID> keptLocked = new ArrayList<>();
		for (OccurrencePlanner.Planned planned : OccurrencePlanner.plan(spans, zone, now, until, isHoliday,
				agreement.getHolidayRule(), pauses)) {
			OccurrenceEntity existing = bySlot.remove(planned.slot());
			if (existing == null) {
				OccurrenceEntity occurrence = this.occurrences.save(new OccurrenceEntity(agreement.id(),
						planned.scheduleId(), planned.slot(), planned.startsAt(), planned.endsAt(), zone,
						planned.onPublicHoliday(), null));
				this.transitions.recordCreated(occurrence, "GENERATE", actor, source, null);
				created.add(occurrence.id());
			}
			else if (existing.getStatus() == OccurrenceStatus.SCHEDULED) {
				// An approved extension stays: the planned end plus what was added.
				Instant endsAt = planned.endsAt().plus(existing.getExtension());
				boolean timesDiffer = !existing.getStartsAt().equals(planned.startsAt())
						|| !existing.getEndsAt().equals(endsAt) || existing.isOnPublicHoliday() != planned.onPublicHoliday();
				if (existing.isLockedAt(now, lockWindow)) {
					if (timesDiffer) {
						keptLocked.add(existing.id());
					}
				}
				else if (timesDiffer || !existing.getScheduleId().equals(planned.scheduleId())) {
					existing.retime(planned.scheduleId(), planned.startsAt(), endsAt, planned.onPublicHoliday());
					if (timesDiffer) {
						retimed.add(existing.id());
					}
				}
			}
		}
		for (OccurrenceEntity unwanted : bySlot.values()) {
			if (unwanted.getStatus() != OccurrenceStatus.SCHEDULED) {
				continue;
			}
			if (unwanted.isLockedAt(now, lockWindow)) {
				keptLocked.add(unwanted.id());
			}
			else {
				this.transitions.apply(unwanted, OccurrenceEvent.CANCEL, actor, source, "plan-changed", changeRequestId);
				unwanted.releaseSlot();
				cancelled.add(unwanted.id());
			}
		}

		Instant next = OccurrencePlanner.hasSlotsAfter(spans, zone, until, agreement.getHolidayRule())
				? now.plus(this.properties.horizonRefreshInterval()) : null;
		agreement.recordGeneration(until, next);
		if (next != null) {
			this.timers.schedule(new TimerRequest(TimerTarget.of(SchedulingRecords.AGREEMENT, agreement.id()), ACTION,
					next, Map.of(GENERATION, Integer.toString(agreement.getGenerationNumber())),
					ACTION + ":" + agreement.id() + ":" + agreement.getGenerationNumber()));
		}
		Result result = new Result(created, retimed, cancelled, keptLocked);
		if (result.changedAnything()) {
			this.events.publishEvent(new OccurrencesGenerated(UuidV7.next(), MarketScope.require(), agreement.id(),
					created, retimed, cancelled, keptLocked));
		}
		return result;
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
