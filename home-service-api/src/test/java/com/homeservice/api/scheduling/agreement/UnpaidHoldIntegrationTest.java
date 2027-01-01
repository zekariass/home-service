package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.CUSTOMER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.STAFF;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.scheduling.agreement.ChangeRequestRefusedException.Reason;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * A recurring plan's unpaid hold ({@link AgreementService#setUnpaidHold}; Plan P1.R1, Design §6.3)
 * against the real database: what it skips, what it leaves and reports, and what releasing it
 * restores. The plan has visits on Monday, Wednesday and Friday at 09:00 in Addis Ababa for four
 * weeks from Monday 4 September 2028.
 */
@IntegrationTest
@RecordApplicationEvents
class UnpaidHoldIntegrationTest {

	static final LocalDate PLAN_START = LocalDate.of(2028, 9, 4);

	/** Friday 1 September 2028, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	static final Actor BILLING = Actor.system("billing-unpaid-hold");

	@Autowired
	AgreementService agreements;

	@Autowired
	ChangeRequestService changeRequests;

	@Autowired
	ConfigVersions versions;

	@Autowired
	List<ConfigType> configTypes;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	@Autowired
	ApplicationEvents events;

	SchedulingFixtures fixtures;

	String policyKey;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW.minus(Duration.ofDays(1)));
		this.fixtures = new SchedulingFixtures(this.versions, this.configTypes, this.jdbc);
		this.policyKey = SchedulingFixtures.freshPolicyKey();
		this.fixtures.publishIllustrativePolicies(this.policyKey);
		this.clock.fixAt(NOW);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	/**
	 * Review of PR #128: releasing the hold brings back the customer's rescheduled visit (the same
	 * row), and neither a customer's skip nor a pause's; a reschedule into held dates is refused.
	 */
	@Test
	void releasingTheHoldRestoresTheVisitsItSkippedAndNoOthers() {
		AgreementView plan = plan();
		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console", null));
		OccurrenceView monday11 = visitOn(plan, 11);
		OccurrenceView wednesday13 = visitOn(plan, 13);
		OccurrenceView friday15 = visitOn(plan, 15);
		ChangeRequestView skip = request(new NewChangeRequest.Skip(wednesday13.id()));
		approve(skip);
		ChangeRequestView moved = approve(
				request(new NewChangeRequest.Reschedule(friday15.id(), LocalDateTime.of(2028, 9, 16, 14, 0))));
		OccurrenceView replacement = occurrence(moved.replacementOccurrenceId());
		approve(request(new NewChangeRequest.Pause(plan.id(), LocalDate.of(2028, 9, 20), LocalDate.of(2028, 9, 22))));
		Map<LocalDate, OccurrenceStatus> before = statusByDate(plan);

		inEthiopia(() -> this.agreements.setUnpaidHold(plan.id(), LocalDate.of(2028, 9, 11), BILLING, "system"));

		assertThat(occurrence(monday11.id()).status()).isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(occurrence(monday11.id()).slot()).as("it keeps its slot").isNotNull();
		assertThat(occurrence(replacement.id()).status()).isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(lastReason(monday11)).isEqualTo(AgreementService.UNPAID_HOLD);
		assertThat(openVisits(plan)).allSatisfy(
				visit -> assertThat(visit.localStart().toLocalDate()).isBefore(LocalDate.of(2028, 9, 11)));
		// A reschedule into the held dates is refused while the hold lasts.
		OccurrenceView friday8 = visitOn(plan, 8);
		assertThatThrownBy(() -> request(new NewChangeRequest.Reschedule(friday8.id(), LocalDateTime.of(2028, 9, 12, 14, 0))))
			.isInstanceOfSatisfying(ChangeRequestRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(Reason.INVALID_TIME));

		inEthiopia(() -> this.agreements.setUnpaidHold(plan.id(), null, BILLING, "system"));

		// The same rows come back, with no second visit on any day; the rest is as before the hold.
		assertThat(occurrence(monday11.id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(lastReason(monday11)).isEqualTo(AgreementService.UNPAID_HOLD_RELEASED);
		assertThat(occurrence(replacement.id()).status()).as("the customer's rescheduled visit")
			.isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(occurrence(friday15.id()).status()).isEqualTo(OccurrenceStatus.RESCHEDULED);
		assertThat(occurrence(wednesday13.id()).status()).as("the customer's skip").isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(statusByDate(plan)).as("a pause's skips stay")
			.containsEntry(LocalDate.of(2028, 9, 20), OccurrenceStatus.SKIPPED)
			.containsEntry(LocalDate.of(2028, 9, 22), OccurrenceStatus.SKIPPED)
			.isEqualTo(before);
		assertThat(openVisits(plan)).extracting(visit -> visit.localStart().toLocalDate()).doesNotHaveDuplicates();
		long openOn15And16 = openVisits(plan).stream()
			.filter(visit -> List.of(LocalDate.of(2028, 9, 15), LocalDate.of(2028, 9, 16))
				.contains(visit.localStart().toLocalDate()))
			.count();
		assertThat(openOn15And16).isEqualTo(1);
	}

	/**
	 * A provider-confirmed visit or one inside the lock window goes ahead and is reported for
	 * operations; every other visit from the hold's date is held, whatever its locks (decided by the
	 * owner, 2027-01-01). A hold moved later restores the visits before its new date.
	 */
	@Test
	void confirmedVisitsAndVisitsInsideTheLockWindowGoAheadAndAreReported() {
		AgreementView plan = plan();
		// Saturday 2 September, 15:00 in Addis Ababa: Monday's 09:00 visit is inside the 48-hour window.
		Instant saturday = Instant.parse("2028-09-02T12:00:00Z");
		this.clock.fixAt(saturday);
		this.fixtures.awaitDueGeneration(saturday);
		OccurrenceView monday4 = visitOn(plan, 4);
		OccurrenceView wednesday6 = visitOn(plan, 6);
		OccurrenceView friday8 = visitOn(plan, 8);
		OccurrenceView monday18 = visitOn(plan, 18);
		OccurrenceView wednesday20 = visitOn(plan, 20);
		inEthiopia(() -> this.agreements.lock(monday18.id(), LockReason.ASSIGNED));
		this.fixtures.forceOccurrenceStatus(wednesday20.id(), OccurrenceStatus.PROVIDER_CONFIRMED);
		inEthiopia(() -> this.agreements.lock(friday8.id(), LockReason.INVOICED));
		assertThatThrownBy(() -> inEthiopia(
				() -> this.agreements.setUnpaidHold(plan.id(), LocalDate.of(2028, 9, 4), STAFF, "admin-console")))
			.isInstanceOf(IllegalArgumentException.class);

		inEthiopia(() -> this.agreements.setUnpaidHold(plan.id(), LocalDate.of(2028, 9, 4), BILLING, "system"));

		assertThat(occurrence(monday4.id()).status()).as("inside the lock window").isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(occurrence(monday18.id()).status()).as("assigned, not confirmed").isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(occurrence(wednesday20.id()).status()).as("provider confirmed")
			.isEqualTo(OccurrenceStatus.PROVIDER_CONFIRMED);
		assertThat(occurrence(wednesday6.id()).status()).isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(occurrence(friday8.id()).status()).as("invoiced").isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(this.events.stream(OccurrencesGenerated.class).filter(report -> report.agreementId().equals(plan.id())))
			.anySatisfy(report -> {
				assertThat(report.keptLocked()).containsExactlyInAnyOrder(monday4.id(), wednesday20.id());
				assertThat(report.cancelled()).contains(wednesday6.id(), friday8.id(), monday18.id());
			});

		// The hold moves to the 11th (an earlier cycle was paid): the visits before it come back.
		inEthiopia(() -> this.agreements.setUnpaidHold(plan.id(), LocalDate.of(2028, 9, 11), BILLING, "system"));
		assertThat(occurrence(wednesday6.id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(occurrence(friday8.id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(occurrence(visitOn(plan, 13).id()).status()).isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(occurrence(monday18.id()).status()).as("still held").isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(openVisits(plan)).extracting(visit -> visit.localStart().toLocalDate()).doesNotHaveDuplicates();
	}

	/**
	 * Review of PR #128: a visit held inside the lock window when the hold is released stays skipped
	 * and marked held (it counts as a visit the hold took away); a restored visit loses its mark, so a
	 * customer's later skip of it is never undone by the next release.
	 */
	@Test
	void aVisitInsideTheLockWindowStaysHeldAndARestoredVisitLosesItsMark() {
		AgreementView plan = plan();
		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console", null));
		OccurrenceView monday4 = visitOn(plan, 4);
		OccurrenceView wednesday6 = visitOn(plan, 6);
		OccurrenceView monday11 = visitOn(plan, 11);
		// Friday 1 September, 09:00: Monday's 09:00 visit is 72 hours ahead, outside the window.
		inEthiopia(() -> this.agreements.setUnpaidHold(plan.id(), LocalDate.of(2028, 9, 4), BILLING, "system"));
		assertThat(occurrence(monday4.id()).status()).isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(occurrence(monday4.id()).heldUnpaid()).isTrue();

		// Released on Saturday 2 September at 15:00: Monday's visit is now inside the 48-hour window.
		Instant saturday = Instant.parse("2028-09-02T12:00:00Z");
		this.clock.fixAt(saturday);
		this.fixtures.awaitDueGeneration(saturday);
		inEthiopia(() -> this.agreements.setUnpaidHold(plan.id(), null, BILLING, "system"));
		assertThat(occurrence(monday4.id()).status()).as("inside the lock window").isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(occurrence(monday4.id()).heldUnpaid()).isTrue();
		assertThat(lastReason(monday4)).isEqualTo(AgreementService.UNPAID_HOLD);
		assertThat(occurrence(wednesday6.id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(occurrence(monday11.id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(occurrence(monday11.id()).heldUnpaid()).isFalse();
		assertThat(openVisits(plan)).extracting(visit -> visit.localStart().toLocalDate())
			.doesNotHaveDuplicates()
			.doesNotContain(LocalDate.of(2028, 9, 4));

		// The customer skips the restored Monday 11th; a second hold and release leave it skipped.
		approve(request(new NewChangeRequest.Skip(monday11.id())));
		inEthiopia(() -> this.agreements.setUnpaidHold(plan.id(), LocalDate.of(2028, 9, 11), BILLING, "system"));
		inEthiopia(() -> this.agreements.setUnpaidHold(plan.id(), null, BILLING, "system"));
		assertThat(occurrence(monday11.id()).status()).as("the customer's skip").isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(lastReason(monday11)).isNotEqualTo(AgreementService.UNPAID_HOLD_RELEASED);
	}

	/**
	 * Review of PR #128: applying a change request moves the agreement's version, so a reschedule
	 * applied concurrently with an unpaid hold conflicts with it at commit.
	 */
	@Test
	void applyingAChangeRequestMovesTheAgreementsVersion() {
		AgreementView plan = plan();
		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console", null));
		ChangeRequestView moved = request(
				new NewChangeRequest.Reschedule(visitOn(plan, 13).id(), LocalDateTime.of(2028, 9, 14, 14, 0)));
		long before = inEthiopia(() -> this.agreements.get(plan.id())).version();
		approve(moved);
		assertThat(inEthiopia(() -> this.agreements.get(plan.id())).version()).isGreaterThan(before);
	}

	private AgreementView plan() {
		return this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
				SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP), CUSTOMER, "customer-app")));
	}

	private ChangeRequestView request(NewChangeRequest change) {
		return inEthiopia(() -> this.changeRequests.request(change, CUSTOMER, "customer-app", null));
	}

	private ChangeRequestView approve(ChangeRequestView request) {
		return inEthiopia(() -> this.changeRequests.approve(request.id(), STAFF, "admin-console", null));
	}

	private OccurrenceView occurrence(UUID occurrenceId) {
		return inEthiopia(() -> this.agreements.occurrence(occurrenceId));
	}

	private String lastReason(OccurrenceView visit) {
		return inEthiopia(() -> this.agreements.occurrenceHistory(visit.id())).getLast().reason();
	}

	private List<OccurrenceView> openVisits(AgreementView plan) {
		return inEthiopia(() -> this.agreements.occurrences(plan.id())).stream()
			.filter(visit -> visit.status().isOpen())
			.toList();
	}

	/** The status of each day's slot visit (a rescheduled visit's replacement, which has no slot, aside). */
	private Map<LocalDate, OccurrenceStatus> statusByDate(AgreementView plan) {
		return inEthiopia(() -> this.agreements.occurrences(plan.id())).stream()
			.filter(visit -> visit.slot() != null)
			.collect(Collectors.toMap(visit -> visit.slot().toLocalDate(), OccurrenceView::status));
	}

	private OccurrenceView visitOn(AgreementView agreement, int dayOfSeptember) {
		return inEthiopia(() -> this.agreements.occurrences(agreement.id())).stream()
			.filter(visit -> visit.slot() != null
					&& visit.slot().toLocalDate().equals(LocalDate.of(2028, 9, dayOfSeptember)))
			.findFirst()
			.orElseThrow();
	}

}
