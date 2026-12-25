package com.homeservice.api.provider;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.jspecify.annotations.Nullable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.provider.AvailabilityCalendarView.Day;
import com.homeservice.api.provider.AvailabilityExpansion.ExceptionDay;
import com.homeservice.api.provider.AvailabilityExpansion.Inputs;
import com.homeservice.api.provider.AvailabilityExpansion.LeaveSpan;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionKind;
import com.homeservice.api.provider.ProviderAvailabilityView.ExceptionView;
import com.homeservice.api.provider.ProviderAvailabilityView.TimeSlot;
import com.homeservice.api.provider.ProviderAvailabilityView.WeeklySlot;
import com.homeservice.api.provider.ProviderInvalidInputException.InputError;
import com.homeservice.api.provider.persistence.AvailabilityExceptionEntity;
import com.homeservice.api.provider.persistence.AvailabilityExceptionRepository;
import com.homeservice.api.provider.persistence.ExceptionSlotEntity;
import com.homeservice.api.provider.persistence.ExceptionSlotRepository;
import com.homeservice.api.provider.persistence.LeaveRequestRepository;
import com.homeservice.api.provider.persistence.ProviderAvailabilityEntity;
import com.homeservice.api.provider.persistence.ProviderAvailabilityRepository;
import com.homeservice.api.provider.persistence.ProviderEntity;
import com.homeservice.api.provider.persistence.WeeklySlotEntity;
import com.homeservice.api.provider.persistence.WeeklySlotRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * A provider's availability (Design §7.2, §8.6; provider.yaml "availability"): the weekly pattern
 * and the exceptions, as wall-clock times and local dates in the provider's time zone, and the
 * day-by-day calendar that combines them with approved leave. Every change bumps the
 * availability's own {@code lockVersion} (409 {@code concurrent-change} for a stale one), locks the
 * provider record for the transaction (without bumping the record's version) and publishes
 * {@link ProviderAvailabilityChanged}. Changes are not allowed once the record is closed or
 * offboarded (409). Works in the caller's market scope.
 * OPEN-QUESTION (P1.B0-C, Q14; https://github.com/zekariass/home-service/pull/44): working-hour
 * limits, rest rules, notice for a day off and public holidays are not configured. Placeholder,
 * the contract's: the pattern is accepted as given (assignment checks shift limits), a day off
 * applies at once without approval, and holidays change nothing (providers add a day off).
 */
@Service
public class ProviderAvailabilityService {

	/** At most this many slots a day, a limit of the API (provider.yaml WeeklyPatternInput). */
	public static final int MAX_SLOTS_PER_DAY = 5;

	/** A calendar spans at most this many days, a limit of the API (provider.yaml CalendarTo). */
	public static final int MAX_CALENDAR_DAYS = 35;

	private final ProviderAvailabilityRepository availabilities;

	private final WeeklySlotRepository weeklySlots;

	private final AvailabilityExceptionRepository exceptions;

	private final ExceptionSlotRepository exceptionSlots;

	private final LeaveRequestRepository leave;

	private final ProviderRecords records;

	private final ProviderTimeZones zones;

	private final EntityManager entityManager;

	ProviderAvailabilityService(ProviderAvailabilityRepository availabilities, WeeklySlotRepository weeklySlots,
			AvailabilityExceptionRepository exceptions, ExceptionSlotRepository exceptionSlots,
			LeaveRequestRepository leave, ProviderRecords records, ProviderTimeZones zones,
			EntityManager entityManager) {
		this.availabilities = availabilities;
		this.weeklySlots = weeklySlots;
		this.exceptions = exceptions;
		this.exceptionSlots = exceptionSlots;
		this.leave = leave;
		this.records = records;
		this.zones = zones;
		this.entityManager = entityManager;
	}

	/** The weekly pattern and the exceptions from today on (today in the provider's time zone). */
	@Transactional(readOnly = true)
	public ProviderAvailabilityView get(UUID providerId) {
		return view(this.records.find(providerId));
	}

	/**
	 * Replaces the weekly pattern. It applies from now on; work already committed is not changed
	 * (assignment decides, Q14).
	 * @throws ProviderInvalidInputException {@code overlapping_slots} for two slots of one day that
	 * overlap, {@code too_many_slots} for more than {@link #MAX_SLOTS_PER_DAY} on a day
	 */
	@Transactional
	public ProviderAvailabilityView replaceWeeklyPattern(UUID providerId, long lockVersion, List<WeeklySlot> slots,
			Actor actor) {
		ProviderEntity provider = lockOpen(providerId);
		List<InputError> errors = new ArrayList<>();
		Map<DayOfWeek, List<TimeSlot>> byDay = new EnumMap<>(DayOfWeek.class);
		for (int i = 0; i < slots.size(); i++) {
			WeeklySlot slot = slots.get(i);
			List<TimeSlot> day = byDay.computeIfAbsent(slot.day(), key -> new ArrayList<>());
			if (day.stream().anyMatch(slot.slot()::overlaps)) {
				errors.add(new InputError("/slots/" + i, "overlapping_slots"));
			}
			day.add(slot.slot());
			if (day.size() == MAX_SLOTS_PER_DAY + 1) {
				errors.add(new InputError("/slots/" + i, "too_many_slots"));
			}
		}
		ProviderService.throwIfAny(errors);
		changeAvailability(provider, lockVersion, actor);
		this.weeklySlots.deleteByProvider(providerId);
		for (WeeklySlot slot : slots) {
			this.weeklySlots.save(new WeeklySlotEntity(providerId, slot.day(), slot.startTime(), slot.endTime()));
		}
		return changed(provider);
	}

	/**
	 * Adds one day that differs from the weekly pattern: a day off, or changed hours.
	 * @throws ProviderInvalidInputException {@code date_passed} for a date before today,
	 * {@code exception_exists} for a date that already has one, {@code overlapping_slots}
	 */
	@Transactional
	public ProviderAvailabilityView addException(UUID providerId, long lockVersion, LocalDate date, ExceptionKind kind,
			List<TimeSlot> slots, Actor actor) {
		ProviderEntity provider = lockOpen(providerId);
		if ((kind == ExceptionKind.CHANGED_HOURS) == slots.isEmpty()) {
			throw new IllegalArgumentException("CHANGED_HOURS has slots; DAY_OFF has none");
		}
		List<InputError> errors = new ArrayList<>();
		if (date.isBefore(today(provider))) {
			errors.add(new InputError("/date", "date_passed"));
		}
		else if (this.exceptions.existsByProviderIdAndDate(providerId, date)) {
			errors.add(new InputError("/date", "exception_exists"));
		}
		for (int i = 0; i < slots.size(); i++) {
			for (int j = 0; j < i; j++) {
				if (slots.get(i).overlaps(slots.get(j))) {
					errors.add(new InputError("/slots/" + i, "overlapping_slots"));
					break;
				}
			}
		}
		ProviderService.throwIfAny(errors);
		changeAvailability(provider, lockVersion, actor);
		AvailabilityExceptionEntity exception = this.exceptions
			.save(new AvailabilityExceptionEntity(providerId, date, kind, ProviderActor.of(actor)));
		for (TimeSlot slot : slots) {
			this.exceptionSlots.save(new ExceptionSlotEntity(exception.id(), slot.startTime(), slot.endTime()));
		}
		return changed(provider);
	}

	/**
	 * Removes an exception whose date has not passed (409 otherwise), so the weekly pattern applies
	 * that day again.
	 * @throws AvailabilityExceptionNotFoundException if it is not one of this provider's
	 */
	@Transactional
	public ProviderAvailabilityView removeException(UUID providerId, UUID exceptionId, long lockVersion, Actor actor) {
		ProviderEntity provider = this.records.lock(providerId);
		AvailabilityExceptionEntity exception = this.exceptions.findById(exceptionId)
			.filter(found -> found.getProviderId().equals(providerId))
			.orElseThrow(() -> new AvailabilityExceptionNotFoundException(exceptionId));
		requireOpen(provider);
		ProviderAvailabilityEntity availability = existing(provider, lockVersion);
		if (exception.getDate().isBefore(today(provider))) {
			throw new ProviderStateConflictException("The exception's date has passed");
		}
		markChanged(availability, provider, actor);
		this.exceptionSlots.deleteByException(exceptionId);
		this.exceptions.delete(exception);
		return changed(provider);
	}

	/**
	 * The calendar from {@code from} to {@code to} (local dates in the provider's time zone,
	 * inclusive, at most {@link #MAX_CALENDAR_DAYS} days): when the provider is willing to work,
	 * before committed work is taken off. Every day of a closed or offboarded record is empty.
	 */
	@Transactional(readOnly = true)
	public AvailabilityCalendarView calendar(UUID providerId, LocalDate from, LocalDate to) {
		if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= MAX_CALENDAR_DAYS) {
			throw new IllegalArgumentException("A calendar spans 1 to " + MAX_CALENDAR_DAYS + " days");
		}
		ProviderEntity provider = this.records.find(providerId);
		ZoneId zone = zoneOf(provider);
		List<Day> days = AvailabilityExpansion.days(from, to, inputs(provider, zone, from, to));
		if (!provider.getStatus().isOpen()) {
			days = days.stream().map(day -> new Day(day.date(), day.source(), List.of())).toList();
		}
		return new AvailabilityCalendarView(providerId, zone, from, to, days);
	}

	// Changing

	private ProviderEntity lockOpen(UUID providerId) {
		ProviderEntity provider = this.records.lock(providerId);
		requireOpen(provider);
		return provider;
	}

	private static void requireOpen(ProviderEntity provider) {
		if (!provider.getStatus().isOpen()) {
			throw new ProviderStateConflictException("The record is " + provider.getStatus());
		}
	}

	/**
	 * The API's {@code lockVersion} of an availability: its row's version plus one, and 0 while
	 * there is no row. So the first change, which must send 0, answers 1, and a second caller who
	 * also read "nothing set" is refused instead of overwriting it (the provider row's lock orders
	 * the two).
	 */
	static long lockVersionOf(@Nullable ProviderAvailabilityEntity availability) {
		return (availability == null) ? 0 : availability.getVersion() + 1;
	}

	private static void requireLockVersion(ProviderAvailabilityEntity availability, long lockVersion) {
		if (lockVersionOf(availability) != lockVersion) {
			throw new ObjectOptimisticLockingFailureException(ProviderAvailabilityEntity.class, availability.id());
		}
	}

	/**
	 * Marks the availability changed, so its version goes up by one: through the changed columns
	 * when they are flushed, or forced when the change left them as they were.
	 */
	private void markChanged(ProviderAvailabilityEntity availability, ProviderEntity provider, Actor actor) {
		if (!availability.changed(this.zones.of(provider.getHomeZoneId()), ProviderActor.of(actor),
				this.records.now())) {
			this.entityManager.lock(availability, LockModeType.PESSIMISTIC_FORCE_INCREMENT);
		}
	}

	/** The availability, checked against the version the caller read and marked changed; created by the first change. */
	private void changeAvailability(ProviderEntity provider, long lockVersion, Actor actor) {
		ZoneId zone = this.zones.of(provider.getHomeZoneId());
		ProviderAvailabilityEntity availability = this.availabilities.findByProviderId(provider.id()).orElse(null);
		if (availability != null) {
			requireLockVersion(availability, lockVersion);
			markChanged(availability, provider, actor);
			return;
		}
		if (lockVersion != 0) {
			throw new ObjectOptimisticLockingFailureException(ProviderAvailabilityEntity.class, provider.id());
		}
		this.availabilities
			.saveAndFlush(new ProviderAvailabilityEntity(provider.id(), zone, ProviderActor.of(actor), this.records.now()));
	}

	/** The existing availability at the version the caller read; with none, nothing can be removed. */
	private ProviderAvailabilityEntity existing(ProviderEntity provider, long lockVersion) {
		ProviderAvailabilityEntity availability = this.availabilities.findByProviderId(provider.id())
			.orElseThrow(() -> new ObjectOptimisticLockingFailureException(ProviderAvailabilityEntity.class, provider.id()));
		requireLockVersion(availability, lockVersion);
		return availability;
	}

	private ProviderAvailabilityView changed(ProviderEntity provider) {
		this.records.flush();
		this.records.publish(new ProviderAvailabilityChanged(UuidV7.next(), MarketScope.require(), provider.id()));
		return view(provider);
	}

	// Reading

	private ZoneId zoneOf(ProviderEntity provider) {
		return this.availabilities.findByProviderId(provider.id())
			.map(ProviderAvailabilityEntity::getTimeZone)
			.orElseGet(() -> this.zones.of(provider.getHomeZoneId()));
	}

	private LocalDate today(ProviderEntity provider) {
		return LocalDate.ofInstant(this.records.now(), zoneOf(provider));
	}

	private ProviderAvailabilityView view(ProviderEntity provider) {
		ProviderAvailabilityEntity availability = this.availabilities.findByProviderId(provider.id()).orElse(null);
		ZoneId zone = (availability != null) ? availability.getTimeZone() : this.zones.of(provider.getHomeZoneId());
		List<WeeklySlot> pattern = this.weeklySlots.findByProviderIdOrderByWeekdayAscStartTimeAsc(provider.id())
			.stream()
			.map(slot -> new WeeklySlot(slot.getWeekday(), slot.getStartTime(), slot.getEndTime()))
			// Monday first: the column holds the weekday's name, which sorts alphabetically.
			.sorted(Comparator.comparing(WeeklySlot::day).thenComparing(WeeklySlot::startTime))
			.toList();
		List<AvailabilityExceptionEntity> upcoming = this.exceptions
			.findByProviderIdAndDateGreaterThanEqualOrderByDateAsc(provider.id(), LocalDate.ofInstant(this.records.now(), zone));
		Map<UUID, List<TimeSlot>> slots = slotsOf(upcoming);
		List<ExceptionView> exceptionViews = upcoming.stream()
			.map(exception -> new ExceptionView(exception.id(), exception.getDate(), exception.getKind(),
					slots.getOrDefault(exception.id(), List.of()), exception.getCreatedBy(),
					ProviderRecords.required(exception.getCreatedAt())))
			.toList();
		if (availability == null) {
			return new ProviderAvailabilityView(provider.id(), zone, pattern, exceptionViews,
					ProviderRecords.required(provider.getCreatedAt()), null, 0);
		}
		return new ProviderAvailabilityView(provider.id(), zone, pattern, exceptionViews, availability.getChangedAt(),
				availability.getUpdatedBy(), lockVersionOf(availability));
	}

	private Map<UUID, List<TimeSlot>> slotsOf(List<AvailabilityExceptionEntity> rows) {
		if (rows.isEmpty()) {
			return Map.of();
		}
		return this.exceptionSlots.findByExceptionIdInOrderByStartTimeAsc(rows.stream().map(AvailabilityExceptionEntity::id).toList())
			.stream()
			.collect(Collectors.groupingBy(ExceptionSlotEntity::getExceptionId, LinkedHashMap::new,
					Collectors.mapping(slot -> new TimeSlot(slot.getStartTime(), slot.getEndTime()), Collectors.toList())));
	}

	/** One provider's inputs for the dates {@code from} to {@code to}. */
	private Inputs inputs(ProviderEntity provider, ZoneId zone, LocalDate from, LocalDate to) {
		Map<DayOfWeek, List<TimeSlot>> pattern = new EnumMap<>(DayOfWeek.class);
		for (WeeklySlotEntity slot : this.weeklySlots.findByProviderIdOrderByWeekdayAscStartTimeAsc(provider.id())) {
			pattern.computeIfAbsent(slot.getWeekday(), key -> new ArrayList<>())
				.add(new TimeSlot(slot.getStartTime(), slot.getEndTime()));
		}
		List<AvailabilityExceptionEntity> rows = this.exceptions.findByProviderIdAndDateBetweenOrderByDateAsc(provider.id(),
				from, to);
		Map<UUID, List<TimeSlot>> slots = slotsOf(rows);
		Map<LocalDate, ExceptionDay> exceptionDays = new LinkedHashMap<>();
		for (AvailabilityExceptionEntity exception : rows) {
			exceptionDays.put(exception.getDate(),
					new ExceptionDay(exception.getKind(), slots.getOrDefault(exception.id(), List.of())));
		}
		List<LeaveSpan> approved = this.leave
			.findOverlapping(provider.id(), EnumSet.of(LeaveRequestStatus.APPROVED), from, to)
			.stream()
			.map(request -> new LeaveSpan(request.getStartsOn(), request.getEndsOn()))
			.toList();
		return new Inputs(zone, pattern, exceptionDays, approved);
	}

}
