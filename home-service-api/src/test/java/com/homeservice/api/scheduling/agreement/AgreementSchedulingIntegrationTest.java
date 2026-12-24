package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.ADDIS_ABABA;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.CUSTOMER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.OTHER_CUSTOMER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.STAFF;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.dates;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.scheduling.policy.PolicyService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.shared.time.TestClock;

/**
 * Agreements, schedules and rolling generation against the real database, the seeded Ethiopia
 * market (its public holidays) and the real timer scheduler. Covers two of the task's done-when
 * criteria: a 4-week plan across Ethiopian holidays, and a plan change that regenerates only
 * unlocked future occurrences.
 * <p>
 * The plan runs Monday 4 September to Sunday 1 October 2028, Monday, Wednesday and Friday at 09:00
 * in Addis Ababa. Enkutatash (Meskerem 1) falls on Monday 11 September 2028 and Meskel (Meskerem
 * 17) on Wednesday 27 September, both seeded by the markets module.
 */
@IntegrationTest
@RecordApplicationEvents
class AgreementSchedulingIntegrationTest {

	static final LocalDate PLAN_START = LocalDate.of(2028, 9, 4);

	static final Instant PLAN_END = Instant.parse("2028-10-01T21:00:00Z");

	/** Friday 1 September 2028, 09:00 in Addis Ababa: before the plan starts. */
	static final Instant BEFORE_PLAN = Instant.parse("2028-09-01T06:00:00Z");

	static final LocalDate ENKUTATASH = LocalDate.of(2028, 9, 11);

	static final LocalDate MESKEL = LocalDate.of(2028, 9, 27);

	static final Duration TIMEOUT = Duration.ofSeconds(30);

	@Autowired
	AgreementService agreements;

	@Autowired
	ChangeRequestService changeRequests;

	@Autowired
	PolicyService policies;

	@Autowired
	ConfigVersions versions;

	@Autowired
	List<ConfigType> configTypes;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	Timers timers;

	@Autowired
	TestClock clock;

	@Autowired
	ApplicationEvents events;

	SchedulingFixtures fixtures;

	String policyKey;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(BEFORE_PLAN.minus(Duration.ofDays(1)));
		this.fixtures = new SchedulingFixtures(this.versions, this.configTypes, this.jdbc);
		this.policyKey = SchedulingFixtures.freshPolicyKey();
		this.fixtures.publishIllustrativePolicies(this.policyKey);
		this.clock.fixAt(BEFORE_PLAN);
	}

	/** Moves the clock, then lets the generation timers now due run (see the fixture). */
	private void moveClockTo(Instant now) {
		this.clock.fixAt(now);
		this.fixtures.awaitDueGeneration(now);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	// --- Done when: a 4-week plan generates the right occurrences across an Ethiopian holiday ---

	@Test
	void aFourWeekPlanThatSkipsHolidaysHasNoVisitOnEnkutatashOrMeskel() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.SKIP));
		generateThrough(plan.id(), PLAN_END);

		List<OccurrenceView> visits = occurrences(plan.id());
		assertThat(dates(visits)).containsExactly(day(4), day(6), day(8), day(13), day(15), day(18), day(20), day(22),
				day(25), day(29));
		assertThat(visits).allSatisfy(visit -> {
			assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
			assertThat(visit.localStart().toLocalTime()).isEqualTo(LocalTime.of(9, 0));
			assertThat(Duration.between(visit.startsAt(), visit.endsAt())).isEqualTo(Duration.ofHours(4));
			assertThat(visit.timeZone()).isEqualTo(ADDIS_ABABA);
			assertThat(visit.onPublicHoliday()).isFalse();
		});
		assertThat(visits.getFirst().startsAt()).isEqualTo(Instant.parse("2028-09-04T06:00:00Z"));
		// The plan is used up: no more generation timer is pending.
		assertThat(pendingGenerationTimer(plan.id())).isNull();
	}

	@Test
	void aFourWeekPlanThatKeepsHolidaysHasAllTwelveVisitsWithTheHolidaysMarked() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP));
		generateThrough(plan.id(), PLAN_END);

		List<OccurrenceView> visits = occurrences(plan.id());
		assertThat(visits).hasSize(12);
		assertThat(visits).filteredOn(OccurrenceView::onPublicHoliday)
			.extracting(visit -> visit.localStart().toLocalDate())
			.containsExactly(ENKUTATASH, MESKEL);
	}

	@Test
	void aFourWeekPlanThatMovesHolidaysVisitsOnTheNextFreeDayInstead() {
		AgreementView plan = create(
				SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.MOVE_TO_NEXT_FREE_DAY));
		generateThrough(plan.id(), PLAN_END);

		List<OccurrenceView> visits = occurrences(plan.id());
		assertThat(dates(visits)).containsExactly(day(4), day(6), day(8), day(12), day(13), day(15), day(18), day(20),
				day(22), day(25), day(28), day(29));
		assertThat(visits).filteredOn(visit -> visit.localStart().toLocalDate().equals(day(12)))
			.singleElement()
			.satisfies(moved -> assertThat(moved.slot()).isEqualTo(ENKUTATASH.atTime(9, 0)));
	}

	@Test
	void withoutARuleTheAgreementGetsTheConfiguredDefault() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, null));

		assertThat(plan.holidayRule()).isEqualTo(HolidayRule.KEEP);
	}

	// --- Rolling generation ---

	@Test
	void occurrencesAreGeneratedOnlyUpToTheHorizonAndTheTimerMovesItOn() {
		AgreementView plan = create(SchedulingFixtures.placement(this.policyKey, PLAN_START));

		// The placement is open-ended; only the horizon's slots exist.
		Instant horizonEnd = BEFORE_PLAN.plus(Duration.ofDays(28));
		assertThat(plan.generatedUntil()).isEqualTo(horizonEnd);
		assertThat(occurrences(plan.id())).isNotEmpty().allMatch(shift -> shift.startsAt().isBefore(horizonEnd));
		int before = occurrences(plan.id()).size();

		Timer next = pendingGenerationTimer(plan.id());
		assertThat(next).isNotNull();
		assertThat(next.dueAt()).isEqualTo(BEFORE_PLAN.plus(Duration.ofDays(1)));
		fire(next);

		// One day later, one more working day (Saturday 30 September 2028) is inside the horizon.
		List<OccurrenceView> after = occurrences(plan.id());
		assertThat(after).hasSize(before + 1);
		assertThat(after.getLast().localStart().toLocalDateTime()).isEqualTo(LocalDateTime.of(2028, 9, 30, 8, 0));
		assertThat(pendingGenerationTimer(plan.id())).isNotNull();
	}

	@Test
	void creatingTheAgreementForTheSameOfferAgainReturnsTheFirstOne() {
		NewAgreement request = SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP);
		AgreementView first = create(request);

		AgreementView again = inEthiopia(() -> this.agreements.createFromAcceptedOffer(request, CUSTOMER, "customer-app"));

		assertThat(again.id()).isEqualTo(first.id());
		NewAgreement otherVersion = new NewAgreement(request.offerId(), 2, request.kind(), request.payerCustomerId(),
				request.recipientCustomerId(), null, request.policyKey(), request.serviceTimeZone(), request.schedule(),
				request.agreedPrice(), request.holidayRule());
		assertThatExceptionOfType(OfferAlreadyAgreedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.agreements.createFromAcceptedOffer(otherVersion, CUSTOMER, "customer-app")))
			.satisfies(refused -> assertThat(refused.agreementId()).isEqualTo(first.id()));
		assertThat(occurrences(first.id())).hasSize(occurrences(first.id()).size());
		assertThat(this.jdbc.sql("SELECT count(*) FROM agreements WHERE offer_id = :offer")
			.param("offer", request.offerId())
			.query(Long.class)
			.single()).isEqualTo(1);
	}

	@Test
	void theAgreementHoldsThePolicyVersionsInForceWhenItWasCreated() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP));

		assertThat(plan.policies()).containsOnlyKeys(PolicyKind.CANCELLATION, PolicyKind.RESCHEDULING,
				PolicyKind.OVERTIME, PolicyKind.REPLACEMENT);
		assertThat(plan.policies().get(PolicyKind.CANCELLATION)).isEqualTo(inEthiopia(
				() -> this.policies.activeAt(PolicyKind.CANCELLATION, this.policyKey, BEFORE_PLAN)).orElseThrow());
		assertThat(plan.reference()).startsWith("PL-");
		assertThat(plan.status()).isEqualTo(AgreementStatus.AWAITING_PAYMENT);
		assertThat(inEthiopia(() -> this.agreements.history(plan.id()))).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("AWAITING_PAYMENT");
	}

	@Test
	void aOneTimeOrderHasExactlyOneOccurrenceEvenBeyondTheHorizon() {
		AgreementView order = create(
				SchedulingFixtures.oneTimeOrder(this.policyKey, LocalDate.of(2028, 12, 2), LocalTime.of(14, 30)));

		assertThat(occurrences(order.id())).singleElement().satisfies(visit -> {
			assertThat(visit.startsAt()).isEqualTo(Instant.parse("2028-12-02T11:30:00Z"));
			assertThat(visit.endsAt()).isEqualTo(Instant.parse("2028-12-02T15:30:00Z"));
		});
		assertThat(pendingGenerationTimer(order.id())).isNull();
	}

	@Test
	void aOneTimeOrderInThePastIsRefused() {
		NewAgreement past = SchedulingFixtures.oneTimeOrder(this.policyKey, LocalDate.of(2028, 8, 30), LocalTime.of(9, 0));

		assertThatIllegalArgumentException()
			.isThrownBy(() -> inEthiopia(() -> this.agreements.createFromAcceptedOffer(past, CUSTOMER, "customer-app")));
	}

	@Test
	void instantsAreWorkedOutInTheServiceTimeZoneAcrossADaylightSavingChange() {
		// Europe/Berlin goes back from UTC+2 to UTC+1 on Sunday 29 October 2028. The schedule's local
		// 09:00 stays 09:00 on both sides, and the local columns survive a round trip whatever the
		// JVM's default zone is.
		ZoneId berlin = ZoneId.of("Europe/Berlin");
		moveClockTo(Instant.parse("2028-10-20T00:00:00Z"));
		AgreementView plan = create(SchedulingFixtures.plan(this.policyKey,
				new ScheduleRule.Weekly(LocalDate.of(2028, 10, 21), LocalDate.of(2028, 11, 4), EnumSet.of(DayOfWeek.SATURDAY),
						LocalTime.of(9, 0), Duration.ofHours(3), 1),
				berlin, HolidayRule.KEEP));

		assertThat(occurrences(plan.id())).extracting(OccurrenceView::startsAt)
			.containsExactly(Instant.parse("2028-10-21T07:00:00Z"), Instant.parse("2028-10-28T07:00:00Z"),
					Instant.parse("2028-11-04T08:00:00Z"));
		assertThat(inEthiopia(() -> this.agreements.get(plan.id())).schedule().rule().startTime())
			.isEqualTo(LocalTime.of(9, 0));
		assertThat(this.jdbc.sql("SELECT start_time::text FROM schedules WHERE agreement_id = :id")
			.param("id", plan.id())
			.query(String.class)
			.single()).isEqualTo("09:00:00");
		assertThat(this.jdbc.sql("SELECT slot_local_start::text FROM occurrences WHERE agreement_id = :id ORDER BY starts_at")
			.param("id", plan.id())
			.query(String.class)
			.list()).containsExactly("2028-10-21 09:00:00", "2028-10-28 09:00:00", "2028-11-04 09:00:00");
	}

	// --- Done when: changing a plan regenerates only unlocked future occurrences ---

	@Test
	void aPlanChangeRegeneratesOnlyTheUnlockedFutureOccurrences() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP));
		generateThrough(plan.id(), PLAN_END);
		Map<LocalDate, OccurrenceView> before = byDate(occurrences(plan.id()));
		// Wednesday 13 September is assigned to a provider.
		UUID assigned = before.get(day(13)).id();
		inEthiopia(() -> this.agreements.lock(assigned, LockReason.ASSIGNED));

		// Sunday 10 September, 09:00. Monday 11 is inside the 48-hour lock window; 4, 6 and 8 are past.
		Instant now = Instant.parse("2028-09-10T06:00:00Z");
		moveClockTo(now);
		ScheduleRule.Weekly tuesdaysAndThursdays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY), LocalTime.of(10, 0), Duration.ofHours(3), 1);
		ChangeRequestView scopeChange = inEthiopia(() -> this.changeRequests.request(
				new NewChangeRequest.ScopeChange(plan.id(), tuesdaysAndThursdays, null), CUSTOMER, "customer-app", null));
		this.events.clear();
		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		// The assigned Wednesday the new plan no longer has is kept, and reported for operations.
		assertThat(this.events.stream(OccurrencesGenerated.class)).singleElement()
			.satisfies(report -> assertThat(report.keptLocked()).containsExactly(assigned));
		this.fixtures.assertNoTwoOpenVisitsAtOnce(plan.id());
		// The view shows the version in effect now and the one that takes over.
		AgreementView changed = inEthiopia(() -> this.agreements.get(plan.id()));
		assertThat(changed.schedule().number()).isEqualTo(1);
		assertThat(changed.nextSchedule()).isNotNull().satisfies(next -> assertThat(next.number()).isEqualTo(2));
		List<OccurrenceView> after = occurrences(plan.id());
		Map<UUID, OccurrenceView> byId = after.stream()
			.collect(Collectors.toMap(OccurrenceView::id, Function.identity()));
		// Past and locked occurrences are exactly as they were.
		for (LocalDate kept : List.of(day(4), day(6), day(8), day(11), day(13))) {
			OccurrenceView old = before.get(kept);
			assertThat(byId.get(old.id())).as("occurrence on %s", kept).satisfies(occurrence -> {
				assertThat(occurrence.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
				assertThat(occurrence.startsAt()).isEqualTo(old.startsAt());
				assertThat(occurrence.endsAt()).isEqualTo(old.endsAt());
				assertThat(occurrence.slot()).isEqualTo(old.slot());
			});
		}
		// Unlocked future occurrences of the old plan are cancelled and give up their slots.
		for (LocalDate removed : List.of(day(15), day(18), day(20), day(22), day(25), day(27), day(29))) {
			assertThat(byId.get(before.get(removed).id())).as("occurrence on %s", removed).satisfies(occurrence -> {
				assertThat(occurrence.status()).isEqualTo(OccurrenceStatus.CANCELLED);
				assertThat(occurrence.slot()).isNull();
			});
		}
		// The new plan's slots after the lock window are generated.
		Set<UUID> existingIds = before.values().stream().map(OccurrenceView::id).collect(Collectors.toSet());
		List<OccurrenceView> generated = after.stream().filter(occurrence -> !existingIds.contains(occurrence.id())).toList();
		assertThat(generated).extracting(occurrence -> occurrence.localStart().toLocalDateTime())
			.containsExactly(LocalDateTime.of(2028, 9, 12, 10, 0), LocalDateTime.of(2028, 9, 14, 10, 0),
					LocalDateTime.of(2028, 9, 19, 10, 0), LocalDateTime.of(2028, 9, 21, 10, 0),
					LocalDateTime.of(2028, 9, 26, 10, 0), LocalDateTime.of(2028, 9, 28, 10, 0));
		assertThat(generated).allMatch(occurrence -> occurrence.status() == OccurrenceStatus.SCHEDULED
				&& Duration.between(occurrence.startsAt(), occurrence.endsAt()).equals(Duration.ofHours(3)));
		// The schedule versions hand over at the end of the lock window.
		Instant handover = now.plus(Duration.ofHours(48));
		assertThat(inEthiopia(() -> this.agreements.schedules(plan.id())))
			.extracting(ScheduleView::number, ScheduleView::effectiveFrom, ScheduleView::effectiveUntil)
			.containsExactly(tuple(1, BEFORE_PLAN, handover),
					tuple(2, handover, null));
		assertThat(inEthiopia(() -> this.changeRequests.get(scopeChange.id())).status())
			.isEqualTo(ChangeRequestStatus.APPLIED);
		// The cancellation is in the occurrence's history, with the reason.
		assertThat(inEthiopia(() -> this.agreements.occurrenceHistory(before.get(day(15)).id())).getLast())
			.satisfies(entry -> {
				assertThat(entry.newStatus()).isEqualTo("CANCELLED");
				assertThat(entry.reason()).isEqualTo("plan-changed");
				assertThat(entry.actor()).isEqualTo(ChangeRequestService.APPLIER);
			});
	}

	@Test
	void aPlanChangeOfTheDurationRetimesTheUnlockedOccurrencesInPlace() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP));
		generateThrough(plan.id(), PLAN_END);
		Map<LocalDate, OccurrenceView> before = byDate(occurrences(plan.id()));
		moveClockTo(Instant.parse("2028-09-10T06:00:00Z"));
		ScheduleRule.Weekly shorter = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), LocalTime.of(9, 0),
				Duration.ofHours(3), 1);

		ChangeRequestView scopeChange = inEthiopia(() -> this.changeRequests
			.request(new NewChangeRequest.ScopeChange(plan.id(), shorter, null), CUSTOMER, "customer-app", null));
		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		Map<LocalDate, OccurrenceView> after = byDate(occurrences(plan.id()));
		assertThat(after).hasSameSizeAs(before);
		assertThat(after.get(day(11)).endsAt()).as("inside the lock window").isEqualTo(before.get(day(11)).endsAt());
		assertThat(after.get(day(13))).satisfies(retimed -> {
			assertThat(retimed.id()).isEqualTo(before.get(day(13)).id());
			assertThat(retimed.endsAt()).isEqualTo(Instant.parse("2028-09-13T09:00:00Z"));
			assertThat(retimed.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		});
	}

	@Test
	void aPlanChangeReportsEveryOpenOccurrenceItLeavesAlone() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP));
		generateThrough(plan.id(), PLAN_END);
		Map<LocalDate, OccurrenceView> before = byDate(occurrences(plan.id()));
		// Friday 15 is confirmed by its provider (P1.C1's status), and Monday 18 was rescheduled.
		UUID confirmed = before.get(day(15)).id();
		this.fixtures.forceOccurrenceStatus(confirmed, OccurrenceStatus.PROVIDER_CONFIRMED);
		ChangeRequestView reschedule = inEthiopia(() -> this.changeRequests.request(
				new NewChangeRequest.Reschedule(before.get(day(18)).id(), LocalDateTime.of(2028, 9, 19, 14, 0)), CUSTOMER,
				"customer-app", null));
		UUID replacement = inEthiopia(() -> this.changeRequests.approve(reschedule.id(), STAFF, "admin-console", null))
			.replacementOccurrenceId();

		moveClockTo(Instant.parse("2028-09-10T06:00:00Z"));
		ScheduleRule.Weekly tuesdaysAndThursdays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY), LocalTime.of(10, 0), Duration.ofHours(3), 1);
		ChangeRequestView scopeChange = inEthiopia(() -> this.changeRequests.request(
				new NewChangeRequest.ScopeChange(plan.id(), tuesdaysAndThursdays, null), CUSTOMER, "customer-app", null));
		this.events.clear();
		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		assertThat(this.events.stream(OccurrencesGenerated.class)).singleElement()
			.satisfies(report -> assertThat(report.keptLocked()).containsExactlyInAnyOrder(confirmed, replacement));
		assertThat(occurrence(confirmed).status()).isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(occurrence(replacement).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		this.fixtures.assertNoTwoOpenVisitsAtOnce(plan.id());
	}

	@Test
	void aVisitMovedOffAHolidayWhoseSlotIsPastIsStillFollowedByAPlanChange() {
		// Monday to Thursday; Enkutatash's visit cannot go to Tuesday to Thursday, so it is on Friday 15.
		ScheduleRule.Weekly mondayToThursday = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY),
				LocalTime.of(9, 0), Duration.ofHours(4), 1);
		AgreementView plan = create(SchedulingFixtures.plan(this.policyKey, mondayToThursday, ADDIS_ABABA,
				HolidayRule.MOVE_TO_NEXT_FREE_DAY));
		OccurrenceView moved = occurrences(plan.id()).stream()
			.filter(visit -> visit.slot() != null && visit.slot().toLocalDate().equals(ENKUTATASH))
			.findFirst()
			.orElseThrow();
		assertThat(moved.localStart().toLocalDate()).isEqualTo(day(15));

		// Monday 11, 10:00: the holiday slot is past, the moved visit more than 48 hours ahead.
		moveClockTo(Instant.parse("2028-09-11T07:00:00Z"));
		ScheduleRule.Weekly withFridays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
						DayOfWeek.FRIDAY),
				LocalTime.of(9, 0), Duration.ofHours(4), 1);
		ChangeRequestView scopeChange = inEthiopia(() -> this.changeRequests
			.request(new NewChangeRequest.ScopeChange(plan.id(), withFridays, null), CUSTOMER, "customer-app", null));
		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		// Friday now has its own visit, so the moved one moves on to Saturday.
		assertThat(occurrence(moved.id())).satisfies(visit -> {
			assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
			assertThat(visit.localStart()).isEqualTo(ZonedDateTime.of(2028, 9, 16, 9, 0, 0, 0, ADDIS_ABABA));
		});
		this.fixtures.assertNoTwoOpenVisitsAtOnce(plan.id());
	}

	@Test
	void aHolidayMoveNeverLandsOnTheFirstSlotOfTheNextScheduleVersion() {
		ScheduleRule.Weekly mondays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.MONDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		AgreementView plan = create(
				SchedulingFixtures.plan(this.policyKey, mondays, ADDIS_ABABA, HolidayRule.MOVE_TO_NEXT_FREE_DAY));
		UUID enkutatash = byDate(occurrences(plan.id())).get(day(12)).id();

		// Sunday 10, 00:00: the new version (Tuesdays at 09:00) takes over on Tuesday 12 at 00:00.
		moveClockTo(Instant.parse("2028-09-09T21:00:00Z"));
		ScheduleRule.Weekly tuesdays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.TUESDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		ChangeRequestView scopeChange = inEthiopia(() -> this.changeRequests
			.request(new NewChangeRequest.ScopeChange(plan.id(), tuesdays, null), CUSTOMER, "customer-app", null));
		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		Map<LocalDate, OccurrenceView> after = byDate(occurrences(plan.id()));
		assertThat(after.get(day(12)).slot()).isEqualTo(LocalDateTime.of(2028, 9, 12, 9, 0));
		assertThat(after.get(day(13)).id()).as("Enkutatash's visit moved on").isEqualTo(enkutatash);
		this.fixtures.assertNoTwoOpenVisitsAtOnce(plan.id());
	}

	@Test
	void theDatabaseRefusesTwoOpenVisitsOfAnAgreementAtOneInstant() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP));
		OccurrenceView first = occurrences(plan.id()).getFirst();

		assertThatExceptionOfType(DataIntegrityViolationException.class).isThrownBy(() -> this.jdbc.sql("""
				INSERT INTO occurrences (id, market_id, agreement_id, schedule_id, status, slot_local_start, starts_at,
				  ends_at, time_zone, on_public_holiday, extended_minutes, version, created_at, updated_at)
				SELECT :id, market_id, agreement_id, schedule_id, 'SCHEDULED', NULL, starts_at, ends_at, time_zone,
				  on_public_holiday, 0, 0, created_at, updated_at
				FROM occurrences WHERE id = :first
				""").param("id", UuidV7.next()).param("first", first.id()).update());
	}

	@Test
	void aHolidaySlotWithNoFreeDayIsDroppedAndReported() {
		ScheduleRule.Weekly everyDay = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 9, 17),
				EnumSet.allOf(DayOfWeek.class), LocalTime.of(9, 0), Duration.ofHours(4), 1);

		AgreementView plan = create(
				SchedulingFixtures.plan(this.policyKey, everyDay, ADDIS_ABABA, HolidayRule.MOVE_TO_NEXT_FREE_DAY));

		assertThat(dates(occurrences(plan.id()))).doesNotContain(ENKUTATASH).hasSize(13);
		assertThat(this.events.stream(OccurrencesGenerated.class)).singleElement()
			.satisfies(report -> assertThat(report.dropped()).containsExactly(Instant.parse("2028-09-11T06:00:00Z")));
	}

	// --- Locks and the agreement lifecycle ---

	@Test
	void aLockAndTheLockWindowBothLockAnOccurrence() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP));
		Map<LocalDate, OccurrenceView> visits = byDate(occurrences(plan.id()));

		assertThat(visits.get(day(4)).lockedNow()).as("more than 48 hours ahead").isFalse();
		assertThat(visits.get(day(6)).lockedNow()).isFalse();
		moveClockTo(Instant.parse("2028-09-02T06:00:01Z"));
		assertThat(occurrence(visits.get(day(4)).id()).lockedNow()).as("now within 48 hours").isTrue();

		OccurrenceView invoiced = inEthiopia(() -> this.agreements.lock(visits.get(day(6)).id(), LockReason.INVOICED));
		assertThat(invoiced.locks()).containsExactly(LockReason.INVOICED);
		assertThat(invoiced.lockedNow()).isTrue();
		OccurrenceView unlocked = inEthiopia(() -> this.agreements.unlock(visits.get(day(6)).id(), LockReason.INVOICED));
		assertThat(unlocked.locks()).isEmpty();
		assertThat(unlocked.lockedNow()).isFalse();
	}

	@Test
	void cancellingAnAgreementCancelsItsOpenFutureOccurrencesAndStopsGeneration() {
		AgreementView plan = create(SchedulingFixtures.placement(this.policyKey, PLAN_START));
		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.START_TRIAL, STAFF, "admin-console", null));

		AgreementView cancelled = inEthiopia(
				() -> this.agreements.transition(plan.id(), AgreementEvent.CANCEL, STAFF, "admin-console", "test"));

		assertThat(cancelled.status()).isEqualTo(AgreementStatus.CANCELLED);
		assertThat(occurrences(plan.id())).isNotEmpty().allMatch(shift -> shift.status() == OccurrenceStatus.CANCELLED);
		Timer next = pendingGenerationTimer(plan.id());
		assertThat(next).isNotNull();
		int count = occurrences(plan.id()).size();
		fire(next);
		assertThat(occurrences(plan.id())).hasSize(count);
		assertThat(inEthiopia(() -> this.agreements.history(plan.id()))).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("AWAITING_PAYMENT", "TRIAL", "CANCELLED");
	}

	@Test
	void completingAnAgreementCancelsEveryFutureVisitWithoutALockReasonInsideTheLockWindowToo() {
		AgreementView plan = create(SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP));
		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console",
				null));
		Map<LocalDate, OccurrenceView> visits = byDate(occurrences(plan.id()));
		UUID assigned = visits.get(day(13)).id();
		inEthiopia(() -> this.agreements.lock(assigned, LockReason.ASSIGNED));
		// Saturday 2 September: Monday 4 is inside the lock window, and unassigned.
		moveClockTo(Instant.parse("2028-09-02T06:00:00Z"));
		UUID insideWindow = visits.get(day(4)).id();
		assertThat(occurrence(insideWindow).lockedNow()).isTrue();
		this.events.clear();

		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.COMPLETE, STAFF, "admin-console", null));

		Map<UUID, OccurrenceStatus> statuses = occurrences(plan.id()).stream()
			.collect(Collectors.toMap(OccurrenceView::id, OccurrenceView::status));
		assertThat(statuses).containsEntry(assigned, OccurrenceStatus.SCHEDULED)
			.containsEntry(insideWindow, OccurrenceStatus.CANCELLED);
		assertThat(statuses.entrySet()).filteredOn(entry -> !entry.getKey().equals(assigned))
			.allSatisfy(entry -> assertThat(entry.getValue()).isEqualTo(OccurrenceStatus.CANCELLED));
		assertThat(this.events.stream(OccurrencesGenerated.class)).singleElement()
			.satisfies(report -> assertThat(report.keptLocked()).containsExactly(assigned));
	}

	@Test
	void cancellingAnUnpaidOrderCancelsItsVisitInsideTheLockWindow() {
		// Saturday 2 September 10:00: 25 hours after now, so inside the lock window.
		AgreementView order = create(
				SchedulingFixtures.oneTimeOrder(this.policyKey, LocalDate.of(2028, 9, 2), LocalTime.of(10, 0)));
		OccurrenceView visit = occurrences(order.id()).getFirst();
		assertThat(visit.lockedNow()).isTrue();

		AgreementView cancelled = inEthiopia(() -> this.agreements.transition(order.id(), AgreementEvent.CANCEL, STAFF,
				"admin-console", "never paid"));

		assertThat(cancelled.status()).isEqualTo(AgreementStatus.CANCELLED);
		assertThat(occurrence(visit.id()).status()).isEqualTo(OccurrenceStatus.CANCELLED);
		assertThat(inEthiopia(() -> this.agreements.history(order.id()))).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("AWAITING_PAYMENT", "CANCELLED");
	}

	@Test
	void onlyThePayerGivesNoticeOrAcceptsAnOfferAsACustomer() {
		AgreementView placement = create(SchedulingFixtures.placement(this.policyKey, PLAN_START));
		for (AgreementEvent event : List.of(AgreementEvent.START_TRIAL, AgreementEvent.END_TRIAL)) {
			inEthiopia(() -> this.agreements.transition(placement.id(), event, STAFF, "admin-console", null));
		}

		assertThatExceptionOfType(NotAgreementPartyException.class).isThrownBy(() -> inEthiopia(() -> this.agreements
			.transition(placement.id(), AgreementEvent.GIVE_NOTICE, OTHER_CUSTOMER, "customer-app", null)));
		assertThat(inEthiopia(() -> this.agreements.get(placement.id())).status()).isEqualTo(AgreementStatus.ACTIVE);
		assertThat(inEthiopia(() -> this.agreements.transition(placement.id(), AgreementEvent.GIVE_NOTICE, CUSTOMER,
				"customer-app", null)).status()).isEqualTo(AgreementStatus.NOTICE_PERIOD);

		NewAgreement offer = SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP);
		assertThatExceptionOfType(NotAgreementPartyException.class).isThrownBy(
				() -> inEthiopia(() -> this.agreements.createFromAcceptedOffer(offer, OTHER_CUSTOMER, "customer-app")));
		assertThat(inEthiopia(() -> this.agreements.findByOfferId(offer.offerId()))).isEmpty();
	}

	// --- A kept or rescheduled visit holds its start (re-review R1) ---

	@Test
	void aRescheduleOntoAPlannedSlotBeyondTheHorizonIsRefused() {
		ScheduleRule.Weekly mondays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 12, 31),
				EnumSet.of(DayOfWeek.MONDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		AgreementView plan = create(SchedulingFixtures.plan(this.policyKey, mondays, ADDIS_ABABA, HolidayRule.KEEP));
		// Monday 16 October, 09:00: a slot of the plan beyond the horizon, not generated yet.
		LocalDateTime october16 = LocalDateTime.of(2028, 10, 16, 9, 0);
		assertThat(occurrences(plan.id())).extracting(OccurrenceView::slot).doesNotContain(october16);

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.changeRequests.request(
					new NewChangeRequest.Reschedule(byDate(occurrences(plan.id())).get(day(4)).id(), october16),
					CUSTOMER, "customer-app", null)))
			.satisfies(refused -> assertThat(refused.reason())
				.isEqualTo(ChangeRequestRefusedException.Reason.SLOT_TAKEN));
	}

	@Test
	void aRescheduleOntoASlotAScopeChangePlannedSinceItWasRequestedIsRefusedWhenApproved() {
		ScheduleRule.Weekly mondays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 12, 31),
				EnumSet.of(DayOfWeek.MONDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		AgreementView plan = create(SchedulingFixtures.plan(this.policyKey, mondays, ADDIS_ABABA, HolidayRule.KEEP));
		// Tuesday 17 October, 09:00: free when asked for, beyond the horizon.
		ChangeRequestView reschedule = inEthiopia(() -> this.changeRequests.request(
				new NewChangeRequest.Reschedule(byDate(occurrences(plan.id())).get(day(4)).id(),
						LocalDateTime.of(2028, 10, 17, 9, 0)),
				CUSTOMER, "customer-app", null));
		ScheduleRule.Weekly mondaysAndTuesdays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 12, 31),
				EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		ChangeRequestView scopeChange = inEthiopia(() -> this.changeRequests.request(
				new NewChangeRequest.ScopeChange(plan.id(), mondaysAndTuesdays, null), CUSTOMER, "customer-app", null));
		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.changeRequests.approve(reschedule.id(), STAFF, "admin-console", null)))
			.satisfies(refused -> assertThat(refused.reason())
				.isEqualTo(ChangeRequestRefusedException.Reason.SLOT_TAKEN));
	}

	@Test
	void aSlotWhoseStartARescheduledVisitHoldsAfterItsHolidayIsCancelledLetsRollingGenerationGoOn() {
		ScheduleRule.Weekly mondays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 12, 31),
				EnumSet.of(DayOfWeek.MONDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		// Monday 16 October is announced as a holiday: the plan moves its visit to Tuesday 17.
		LocalDateTime october16 = LocalDateTime.of(2028, 10, 16, 9, 0);
		LocalDateTime october23 = LocalDateTime.of(2028, 10, 23, 9, 0);
		this.fixtures.addHoliday(october16.toLocalDate());
		AgreementView plan = create(
				SchedulingFixtures.plan(this.policyKey, mondays, ADDIS_ABABA, HolidayRule.MOVE_TO_NEXT_FREE_DAY));
		// So Monday 16 at 09:00 is free, and a visit is rescheduled to it.
		ChangeRequestView reschedule = inEthiopia(() -> this.changeRequests.request(
				new NewChangeRequest.Reschedule(byDate(occurrences(plan.id())).get(day(4)).id(), october16), CUSTOMER,
				"customer-app", null));
		UUID replacement = inEthiopia(() -> this.changeRequests.approve(reschedule.id(), STAFF, "admin-console", null))
			.replacementOccurrenceId();
		// The holiday is cancelled: the plan's slot is back at Monday 16, 09:00.
		this.fixtures.removeHoliday(october16.toLocalDate());
		Timer next = pendingGenerationTimer(plan.id());

		// Tuesday 26 September: the rolling run plans 16 and 23 October.
		moveClockTo(Instant.parse("2028-09-26T06:00:00Z"));

		assertThat(inEthiopia(() -> this.timers.find(next.id())).orElseThrow().status()).isEqualTo(TimerStatus.FIRED);
		assertThat(pendingGenerationTimer(plan.id())).isNotNull();
		List<OccurrenceView> visits = occurrences(plan.id());
		assertThat(visits).extracting(OccurrenceView::slot).doesNotContain(october16).contains(october23);
		assertThat(occurrence(Objects.requireNonNull(replacement))).satisfies(visit -> {
			assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
			assertThat(visit.startsAt()).isEqualTo(october16.atZone(ADDIS_ABABA).toInstant());
		});
		this.fixtures.assertNoTwoOpenVisitsAtOnce(plan.id());
	}

	@Test
	void anUnlockedVisitAPlanChangeWouldMoveOntoAHeldStartIsCancelledAndReported() {
		ScheduleRule.Weekly mondays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.MONDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		// Monday 18 is announced as a holiday: its visit moves to Tuesday 19.
		this.fixtures.addHoliday(day(18));
		AgreementView plan = create(
				SchedulingFixtures.plan(this.policyKey, mondays, ADDIS_ABABA, HolidayRule.MOVE_TO_NEXT_FREE_DAY));
		OccurrenceView moved = byDate(occurrences(plan.id())).get(day(19));
		assertThat(moved.slot()).isEqualTo(day(18).atTime(9, 0));
		ChangeRequestView reschedule = inEthiopia(() -> this.changeRequests.request(
				new NewChangeRequest.Reschedule(byDate(occurrences(plan.id())).get(day(4)).id(), day(18).atTime(9, 0)),
				CUSTOMER, "customer-app", null));
		UUID replacement = inEthiopia(() -> this.changeRequests.approve(reschedule.id(), STAFF, "admin-console", null))
			.replacementOccurrenceId();
		// The holiday is cancelled, then a plan change would bring the moved visit back to Monday 18.
		this.fixtures.removeHoliday(day(18));
		ChangeRequestView scopeChange = inEthiopia(() -> this.changeRequests
			.request(new NewChangeRequest.ScopeChange(plan.id(), mondays, null), CUSTOMER, "customer-app", null));
		this.events.clear();

		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		Instant monday18 = Instant.parse("2028-09-18T06:00:00Z");
		assertThat(occurrence(moved.id()).status()).isEqualTo(OccurrenceStatus.CANCELLED);
		assertThat(inEthiopia(() -> this.agreements.occurrenceHistory(moved.id())).getLast().reason())
			.isEqualTo("slot-taken");
		assertThat(occurrence(Objects.requireNonNull(replacement))).satisfies(visit -> {
			assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
			assertThat(visit.startsAt()).isEqualTo(monday18);
		});
		assertThat(this.events.stream(OccurrencesGenerated.class)).singleElement().satisfies(report -> {
			assertThat(report.cancelled()).contains(moved.id());
			assertThat(report.dropped()).containsExactly(monday18);
			assertThat(report.keptLocked()).containsExactly(replacement);
		});
		this.fixtures.assertNoTwoOpenVisitsAtOnce(plan.id());
	}

	@Test
	void aVisitThatStaysAfterItsHolidayIsCancelledHoldsItsStartAgainstAScopeChange() {
		ScheduleRule.Weekly mondays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.MONDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		// Monday 18 to Wednesday 20 are holidays: Monday 18's visit moves to Thursday 21.
		List<LocalDate> holidays = List.of(day(18), day(19), day(20));
		holidays.forEach(this.fixtures::addHoliday);
		AgreementView plan = create(
				SchedulingFixtures.plan(this.policyKey, mondays, ADDIS_ABABA, HolidayRule.MOVE_TO_NEXT_FREE_DAY));
		OccurrenceView moved = byDate(occurrences(plan.id())).get(day(21));
		// Monday 18, 10:00: its slot is past, the moved visit 71 hours ahead (not locked). Then the
		// holidays are cancelled, and a scope change adds Thursdays from Wednesday 20, 10:00.
		moveClockTo(Instant.parse("2028-09-18T07:00:00Z"));
		holidays.forEach(this.fixtures::removeHoliday);
		ScheduleRule.Weekly mondaysAndThursdays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.THURSDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		ChangeRequestView scopeChange = inEthiopia(() -> this.changeRequests.request(
				new NewChangeRequest.ScopeChange(plan.id(), mondaysAndThursdays, null), CUSTOMER, "customer-app", null));
		this.events.clear();

		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		Instant thursday21 = Instant.parse("2028-09-21T06:00:00Z");
		assertThat(occurrence(moved.id())).satisfies(visit -> {
			assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
			assertThat(visit.startsAt()).isEqualTo(thursday21);
		});
		assertThat(occurrences(plan.id())).extracting(OccurrenceView::slot).doesNotContain(day(21).atTime(9, 0));
		assertThat(this.events.stream(OccurrencesGenerated.class)).singleElement()
			.satisfies(report -> assertThat(report.dropped()).contains(thursday21));
		this.fixtures.assertNoTwoOpenVisitsAtOnce(plan.id());
	}

	@Test
	void aScopeChangeWhoseSlotALockedMovedVisitHoldsDropsTheSlotAndReportsIt() {
		ScheduleRule.Weekly mondays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.MONDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		AgreementView plan = create(
				SchedulingFixtures.plan(this.policyKey, mondays, ADDIS_ABABA, HolidayRule.MOVE_TO_NEXT_FREE_DAY));
		// Enkutatash's visit is on Tuesday 12 at 09:00, and assigned.
		OccurrenceView moved = byDate(occurrences(plan.id())).get(day(12));
		assertThat(moved.slot()).isEqualTo(ENKUTATASH.atTime(9, 0));
		inEthiopia(() -> this.agreements.lock(moved.id(), LockReason.ASSIGNED));
		ScheduleRule.Weekly tuesdays = new ScheduleRule.Weekly(PLAN_START, LocalDate.of(2028, 10, 1),
				EnumSet.of(DayOfWeek.TUESDAY), LocalTime.of(9, 0), Duration.ofHours(4), 1);
		ChangeRequestView scopeChange = inEthiopia(() -> this.changeRequests
			.request(new NewChangeRequest.ScopeChange(plan.id(), tuesdays, null), CUSTOMER, "customer-app", null));
		this.events.clear();

		ChangeRequestView applied = inEthiopia(
				() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		assertThat(applied.status()).isEqualTo(ChangeRequestStatus.APPLIED);
		Instant tuesday12 = Instant.parse("2028-09-12T06:00:00Z");
		assertThat(occurrence(moved.id())).satisfies(visit -> {
			assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
			assertThat(visit.startsAt()).isEqualTo(tuesday12);
		});
		assertThat(occurrences(plan.id())).extracting(OccurrenceView::slot).doesNotContain(day(12).atTime(9, 0));
		assertThat(this.events.stream(OccurrencesGenerated.class)).singleElement().satisfies(report -> {
			assertThat(report.dropped()).containsExactly(tuesday12);
			assertThat(report.keptLocked()).containsExactly(moved.id());
		});
		this.fixtures.assertNoTwoOpenVisitsAtOnce(plan.id());
	}

	@Test
	void staffCanCancelAPlacementInItsNoticePeriod() {
		AgreementView placement = create(SchedulingFixtures.placement(this.policyKey, PLAN_START));
		for (AgreementEvent event : List.of(AgreementEvent.START_TRIAL, AgreementEvent.END_TRIAL)) {
			inEthiopia(() -> this.agreements.transition(placement.id(), event, STAFF, "admin-console", null));
		}
		inEthiopia(() -> this.agreements.transition(placement.id(), AgreementEvent.GIVE_NOTICE, CUSTOMER,
				"customer-app", null));

		AgreementView cancelled = inEthiopia(() -> this.agreements.transition(placement.id(), AgreementEvent.CANCEL,
				STAFF, "admin-console", "test"));

		assertThat(cancelled.status()).isEqualTo(AgreementStatus.CANCELLED);
	}

	// --- Helpers ---

	private AgreementView create(NewAgreement agreement) {
		return this.fixtures
			.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(agreement, CUSTOMER, "customer-app")));
	}

	private List<OccurrenceView> occurrences(UUID agreementId) {
		return inEthiopia(() -> this.agreements.occurrences(agreementId));
	}

	private OccurrenceView occurrence(UUID occurrenceId) {
		return inEthiopia(() -> this.agreements.occurrence(occurrenceId));
	}

	/** Fires generation timers, moving the clock to each one's due time, until slots before {@code end} exist. */
	private void generateThrough(UUID agreementId, Instant end) {
		for (int runs = 0; runs < 60; runs++) {
			AgreementView agreement = inEthiopia(() -> this.agreements.get(agreementId));
			Timer next = pendingGenerationTimer(agreementId);
			if (next == null || (agreement.generatedUntil() != null && !agreement.generatedUntil().isBefore(end))) {
				return;
			}
			fire(next);
		}
		throw new AssertionError("Generation did not reach " + end);
	}

	private void fire(Timer timer) {
		moveClockTo(timer.dueAt());
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.timers.find(timer.id())).orElseThrow().status() == TimerStatus.FIRED);
	}

	private Timer pendingGenerationTimer(UUID agreementId) {
		return inEthiopia(() -> this.timers.findByTarget(TimerTarget.of(SchedulingRecords.AGREEMENT, agreementId)))
			.stream()
			.filter(timer -> timer.action().equals(OccurrenceGenerator.ACTION) && timer.status() == TimerStatus.SCHEDULED)
			.findFirst()
			.orElse(null);
	}

	private static Map<LocalDate, OccurrenceView> byDate(List<OccurrenceView> occurrences) {
		return occurrences.stream()
			.filter(occurrence -> occurrence.status() == OccurrenceStatus.SCHEDULED)
			.collect(Collectors.toMap(occurrence -> occurrence.localStart().toLocalDate(), Function.identity()));
	}

	private static LocalDate day(int dayOfSeptember) {
		return LocalDate.of(2028, 9, dayOfSeptember);
	}

}
