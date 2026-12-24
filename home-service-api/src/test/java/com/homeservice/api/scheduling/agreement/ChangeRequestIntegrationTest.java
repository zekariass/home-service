package com.homeservice.api.scheduling.agreement;

import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.CUSTOMER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.OTHER_CUSTOMER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.PROVIDER;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.STAFF;
import static com.homeservice.api.scheduling.agreement.SchedulingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.scheduling.agreement.ChangeRequestRefusedException.Reason;
import com.homeservice.api.scheduling.policy.ChargeOutcome;
import com.homeservice.api.scheduling.policy.PolicyKind;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.timers.Timer;
import com.homeservice.api.shared.timers.TimerStatus;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;
import com.homeservice.api.shared.time.TestClock;

/**
 * Change requests against the real database: each kind requested, evaluated with the
 * agreement's policies (illustrative values), approved and applied or declined, with the status
 * history and timers. Covers the done-when criterion "a skip request is approved, applied and
 * visible in the history".
 */
@IntegrationTest
@RecordApplicationEvents
class ChangeRequestIntegrationTest {

	static final LocalDate PLAN_START = LocalDate.of(2028, 9, 4);

	/** Friday 1 September 2028, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2028-09-01T06:00:00Z");

	static final Duration TIMEOUT = Duration.ofSeconds(30);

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
	Timers timers;

	@Autowired
	TestClock clock;

	@Autowired
	ApplicationEvents events;

	@Autowired
	PlatformTransactionManager transactionManager;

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

	// --- Done when: a skip request is approved, applied and visible in the history ---

	@Test
	void aSkipRequestIsApprovedAppliedAndVisibleInTheHistory() {
		AgreementView plan = plan();
		OccurrenceView wednesday = visitOn(plan, 6);

		ChangeRequestView requested = request(new NewChangeRequest.Skip(wednesday.id()), CUSTOMER);
		assertThat(requested.status()).isEqualTo(ChangeRequestStatus.REQUESTED);
		// More than 24 hours' notice: free under the illustrative cancellation policy.
		assertThat(requested.chargeOutcome()).isEqualTo(ChargeOutcome.FREE);
		assertThat(requested.charge()).isEqualTo(Money.zero("ETB"));
		assertThat(requested.policy()).isEqualTo(plan.policies().get(PolicyKind.CANCELLATION));
		assertThat(requested.evaluatedAt()).isEqualTo(NOW);
		assertThat(expiryTimer(requested.id()).status()).isEqualTo(TimerStatus.SCHEDULED);

		this.clock.advance(Duration.ofMinutes(10));
		ChangeRequestView applied = inEthiopia(
				() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", "customer travelling"));

		assertThat(applied.status()).isEqualTo(ChangeRequestStatus.APPLIED);
		assertThat(applied.decidedAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
		assertThat(applied.appliedAt()).isEqualTo(NOW.plus(Duration.ofMinutes(10)));
		assertThat(occurrence(wednesday.id()).status()).isEqualTo(OccurrenceStatus.SKIPPED);
		assertThat(inEthiopia(() -> this.changeRequests.history(requested.id())))
			.extracting(StatusHistoryEntry::previousStatus, StatusHistoryEntry::newStatus, StatusHistoryEntry::event,
					StatusHistoryEntry::actor, StatusHistoryEntry::source, StatusHistoryEntry::reason)
			.containsExactly(tuple(null, "REQUESTED", "REQUEST", CUSTOMER, "customer-app", null),
					tuple("REQUESTED", "APPROVED", "APPROVE", STAFF, "admin-console", "customer travelling"),
					tuple("APPROVED", "APPLIED", "APPLY", ChangeRequestService.APPLIER, "admin-console", null));
		assertThat(inEthiopia(() -> this.agreements.occurrenceHistory(wednesday.id())))
			.extracting(StatusHistoryEntry::newStatus, StatusHistoryEntry::event, StatusHistoryEntry::reason)
			.containsExactly(tuple("SCHEDULED", "GENERATE", null), tuple("SKIPPED", "SKIP", "skip-requested"));
		assertThat(expiryTimer(requested.id()).status()).isEqualTo(TimerStatus.CANCELLED);

		// Generating again never brings the skipped visit back.
		inEthiopia(() -> this.agreements.generate(plan.id(), Actor.system("occurrence-generation"), "system"));
		assertThat(occurrences(plan)).filteredOn(visit -> visit.slot() != null
				&& visit.slot().toLocalDate().equals(LocalDate.of(2028, 9, 6)))
			.singleElement()
			.satisfies(visit -> assertThat(visit.status()).isEqualTo(OccurrenceStatus.SKIPPED));
	}

	@Test
	void aLateSkipCostsWhatTheCancellationPolicySays() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);
		moveClockTo(monday.startsAt().minus(Duration.ofHours(23)));

		ChangeRequestView requested = request(new NewChangeRequest.Skip(monday.id()), CUSTOMER);

		assertThat(requested.chargeOutcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(requested.charge()).isEqualTo(Money.of("625.00", "ETB"));
		assertThat(requested.providerCompensated()).isTrue();
		// It expires when the visit starts, before the 24-hour response window ends.
		assertThat(requested.expiresAt()).isEqualTo(monday.startsAt());
	}

	@Test
	void theChargeIsTheOneEvaluatedAtTheRequestAndApprovingNeverEvaluatesAgain() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);
		// 25 hours before the visit: free. It expires an hour before the visit.
		moveClockTo(monday.startsAt().minus(Duration.ofHours(25)));
		ChangeRequestView requested = request(new NewChangeRequest.Skip(monday.id()), CUSTOMER);
		assertThat(requested.chargeOutcome()).isEqualTo(ChargeOutcome.FREE);

		// Approved 23 hours before: evaluated now, the policy would charge 50%.
		moveClockTo(monday.startsAt().minus(Duration.ofHours(23)));
		ChangeRequestView applied = inEthiopia(
				() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null));

		assertThat(applied.status()).isEqualTo(ChangeRequestStatus.APPLIED);
		assertThat(applied.chargeOutcome()).isEqualTo(ChargeOutcome.FREE);
		assertThat(applied.charge()).isEqualTo(Money.zero("ETB"));
		assertThat(applied.evaluatedAt()).isEqualTo(requested.evaluatedAt());
	}

	// --- Policy versions an agreement holds (P0.22 open question N3) ---

	@Test
	void aPolicyVersionArchivedBeforeItTookEffectIsNeverCapturedByAnAgreement() {
		ConfigVersion scheduled = this.fixtures.publish(PolicyKind.CANCELLATION, this.policyKey,
				SchedulingFixtures.CANCELLATION_JSON, NOW.plus(Duration.ofDays(2)));
		this.fixtures.archive(PolicyKind.CANCELLATION, scheduled);
		moveClockTo(NOW.plus(Duration.ofDays(3)));

		AgreementView plan = this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
				SchedulingFixtures.fourWeekPlan(this.policyKey, LocalDate.of(2028, 9, 11), HolidayRule.KEEP), CUSTOMER,
				"customer-app")));

		assertThat(plan.policies().get(PolicyKind.CANCELLATION).ref().number()).isEqualTo(scheduled.number() - 1);
		ChangeRequestView skip = request(new NewChangeRequest.Skip(visitOn(plan, 13).id()), CUSTOMER);
		assertThat(skip.policy()).isEqualTo(plan.policies().get(PolicyKind.CANCELLATION));
	}

	@Test
	void aPolicyVersionArchivedAfterItTookEffectStillDecidesForTheAgreementsMadeUnderIt() {
		AgreementView plan = plan();
		ConfigVersion held = inEthiopia(() -> this.versions.get(this.fixtures.type(PolicyKind.CANCELLATION),
				plan.policies().get(PolicyKind.CANCELLATION).ref()));
		this.fixtures.publish(PolicyKind.CANCELLATION, this.policyKey, SchedulingFixtures.CANCELLATION_JSON, null);
		this.fixtures.archive(PolicyKind.CANCELLATION, held);

		ChangeRequestView skip = request(new NewChangeRequest.Skip(visitOn(plan, 6).id()), CUSTOMER);

		assertThat(skip.policy().ref()).isEqualTo(held.ref());
		assertThat(skip.chargeOutcome()).isEqualTo(ChargeOutcome.FREE);
	}

	@Test
	void aSkipTheCustomerTriesToApproveIsRejectedByTheTable() {
		AgreementView plan = plan();
		ChangeRequestView requested = request(new NewChangeRequest.Skip(visitOn(plan, 6).id()), CUSTOMER);

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.changeRequests.approve(requested.id(), CUSTOMER, "customer-app", null)))
			.satisfies(rejected -> assertThat(rejected.guard()).isEqualTo("decided-by-customer"));
		assertThat(get(requested.id()).status()).isEqualTo(ChangeRequestStatus.REQUESTED);
		assertThat(occurrence(visitOn(plan, 6).id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
	}

	@Test
	void aDeclinedSkipChangesNothing() {
		AgreementView plan = plan();
		OccurrenceView wednesday = visitOn(plan, 6);
		ChangeRequestView requested = request(new NewChangeRequest.Skip(wednesday.id()), CUSTOMER);

		ChangeRequestView declined = inEthiopia(
				() -> this.changeRequests.decline(requested.id(), STAFF, "admin-console", "no reason given"));

		assertThat(declined.status()).isEqualTo(ChangeRequestStatus.DECLINED);
		assertThat(occurrence(wednesday.id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(expiryTimer(requested.id()).status()).isEqualTo(TimerStatus.CANCELLED);
	}

	@Test
	void aSecondOpenSkipOfTheSameVisitIsRefused() {
		AgreementView plan = plan();
		OccurrenceView wednesday = visitOn(plan, 6);
		request(new NewChangeRequest.Skip(wednesday.id()), CUSTOMER);

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(new NewChangeRequest.Skip(wednesday.id()), STAFF))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.ALREADY_REQUESTED));
	}

	@Test
	void anUndecidedRequestExpiresByItsTimer() {
		AgreementView plan = plan();
		ChangeRequestView requested = request(new NewChangeRequest.Skip(visitOn(plan, 8).id()), CUSTOMER);
		Timer expiry = expiryTimer(requested.id());
		assertThat(expiry.dueAt()).isEqualTo(NOW.plus(Duration.ofHours(24)));

		moveClockTo(expiry.dueAt());
		await().atMost(TIMEOUT).until(() -> get(requested.id()).status() == ChangeRequestStatus.EXPIRED);

		assertThat(inEthiopia(() -> this.changeRequests.history(requested.id())).getLast())
			.satisfies(entry -> assertThat(entry.actor().type().name()).isEqualTo("SYSTEM"));
		assertThat(occurrence(visitOn(plan, 8).id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
	}

	@Test
	void aSkipOfAOneTimeOrderIsNotAChangeItHas() {
		AgreementView order = this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
				SchedulingFixtures.oneTimeOrder(this.policyKey, LocalDate.of(2028, 9, 9), LocalTime.of(9, 0)), CUSTOMER,
				"customer-app")));

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(new NewChangeRequest.Skip(occurrences(order).getFirst().id()), CUSTOMER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.KIND_NOT_FOR_AGREEMENT));
	}

	@Test
	void aChangeNeedingAPolicyTheAgreementDoesNotHoldIsRefused() {
		String withoutPolicies = SchedulingFixtures.freshPolicyKey();
		AgreementView plan = this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
				SchedulingFixtures.fourWeekPlan(withoutPolicies, PLAN_START, HolidayRule.KEEP), CUSTOMER,
				"customer-app")));

		assertThat(plan.policies()).isEmpty();
		assertThatExceptionOfType(PolicyNotConfiguredException.class)
			.isThrownBy(() -> request(new NewChangeRequest.Skip(visitOn(plan, 6).id()), CUSTOMER))
			.satisfies(refused -> assertThat(refused.kind()).isEqualTo(PolicyKind.CANCELLATION));
	}

	// --- Reschedule ---

	@Test
	void anAppliedRescheduleReplacesTheVisitWithANewLinkedOne() {
		AgreementView plan = plan();
		OccurrenceView friday = visitOn(plan, 8);

		ChangeRequestView requested = request(
				new NewChangeRequest.Reschedule(friday.id(), LocalDateTime.of(2028, 9, 9, 14, 0)), CUSTOMER);
		assertThat(requested.newStartsAt()).isEqualTo(Instant.parse("2028-09-09T11:00:00Z"));
		assertThat(requested.newEndsAt()).isEqualTo(Instant.parse("2028-09-09T15:00:00Z"));
		assertThat(requested.chargeOutcome()).isEqualTo(ChargeOutcome.FREE);
		ChangeRequestView applied = inEthiopia(() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null));

		assertThat(occurrence(friday.id()).status()).isEqualTo(OccurrenceStatus.RESCHEDULED);
		OccurrenceView replacement = occurrence(applied.replacementOccurrenceId());
		assertThat(replacement.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(replacement.replacesOccurrenceId()).isEqualTo(friday.id());
		assertThat(replacement.slot()).isNull();
		assertThat(replacement.startsAt()).isEqualTo(Instant.parse("2028-09-09T11:00:00Z"));
		assertThat(replacement.endsAt()).isEqualTo(Instant.parse("2028-09-09T15:00:00Z"));
	}

	@Test
	void aLateRescheduleCostsTheFixedFee() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);
		moveClockTo(monday.startsAt().minus(Duration.ofHours(5)));

		ChangeRequestView requested = request(
				new NewChangeRequest.Reschedule(monday.id(), LocalDateTime.of(2028, 9, 5, 9, 0)), CUSTOMER);

		assertThat(requested.chargeOutcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(requested.charge()).isEqualTo(Money.of("150.00", "ETB"));
		assertThat(requested.policy()).isEqualTo(plan.policies().get(PolicyKind.RESCHEDULING));
	}

	@Test
	void aRescheduleAfterTheStartIsNotAllowedByThePolicy() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);
		moveClockTo(monday.startsAt().plus(Duration.ofMinutes(5)));

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(
					new NewChangeRequest.Reschedule(monday.id(), LocalDateTime.of(2028, 9, 5, 9, 0)), CUSTOMER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_ALLOWED_BY_POLICY));
		assertThat(inEthiopia(() -> this.changeRequests.forAgreement(plan.id()))).isEmpty();
	}

	// --- Pause ---

	@Test
	void anAppliedPauseSkipsItsVisitsAndPausesAndResumesTheAgreementByTimers() {
		AgreementView plan = plan();
		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console", null));

		ChangeRequestView requested = request(
				new NewChangeRequest.Pause(plan.id(), LocalDate.of(2028, 9, 11), LocalDate.of(2028, 9, 17)), CUSTOMER);
		inEthiopia(() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null));

		Map<LocalDate, OccurrenceStatus> statuses = occurrences(plan).stream()
			.collect(Collectors.toMap(visit -> visit.localStart().toLocalDate(), OccurrenceView::status));
		assertThat(statuses).containsEntry(LocalDate.of(2028, 9, 8), OccurrenceStatus.SCHEDULED)
			.containsEntry(LocalDate.of(2028, 9, 11), OccurrenceStatus.SKIPPED)
			.containsEntry(LocalDate.of(2028, 9, 13), OccurrenceStatus.SKIPPED)
			.containsEntry(LocalDate.of(2028, 9, 15), OccurrenceStatus.SKIPPED)
			.containsEntry(LocalDate.of(2028, 9, 18), OccurrenceStatus.SCHEDULED);
		assertThat(agreement(plan).status()).as("the pause has not started").isEqualTo(AgreementStatus.ACTIVE);

		Timer start = pauseTimer(requested.id(), ChangeRequestService.PAUSE_START_ACTION);
		assertThat(start.dueAt()).isEqualTo(Instant.parse("2028-09-10T21:00:00Z"));
		moveClockTo(start.dueAt());
		await().atMost(TIMEOUT).until(() -> agreement(plan).status() == AgreementStatus.PAUSED);

		Timer end = pauseTimer(requested.id(), ChangeRequestService.PAUSE_END_ACTION);
		assertThat(end.dueAt()).isEqualTo(Instant.parse("2028-09-17T21:00:00Z"));
		moveClockTo(end.dueAt());
		await().atMost(TIMEOUT).until(() -> agreement(plan).status() == AgreementStatus.ACTIVE);
		assertThat(inEthiopia(() -> this.agreements.history(plan.id()))).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("AWAITING_PAYMENT", "ACTIVE", "PAUSED", "ACTIVE");
	}

	@Test
	void aPauseLongerThanTheMaximumIsRefused() {
		AgreementView plan = plan();
		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console", null));

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(
					new NewChangeRequest.Pause(plan.id(), LocalDate.of(2028, 9, 4), LocalDate.of(2028, 10, 2)), CUSTOMER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.INVALID_PAUSE));
	}

	// --- Extension ---

	@Test
	void anExtensionTheProviderAsksForAndTheCustomerApprovesMakesTheVisitLonger() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);
		moveClockTo(monday.startsAt().plus(Duration.ofHours(3)));

		ChangeRequestView requested = request(
				new NewChangeRequest.Extension(monday.id(), Duration.ofHours(1), Money.of("300.00", "ETB")), PROVIDER);
		assertThat(requested.charge()).isEqualTo(Money.of("300.00", "ETB"));
		assertThat(requested.policy()).isEqualTo(plan.policies().get(PolicyKind.OVERTIME));
		assertThat(requested.expiresAt()).isEqualTo(this.clock.instant().plus(Duration.ofMinutes(30)));
		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null)));

		inEthiopia(() -> this.changeRequests.approve(requested.id(), CUSTOMER, "customer-app", null));

		OccurrenceView extended = occurrence(monday.id());
		assertThat(extended.endsAt()).isEqualTo(monday.endsAt().plus(Duration.ofHours(1)));
		assertThat(extended.extension()).isEqualTo(Duration.ofHours(1));
		assertThat(inEthiopia(() -> this.changeRequests.history(requested.id())))
			.extracting(StatusHistoryEntry::event)
			.containsExactly("REQUEST", "CUSTOMER_APPROVE", "APPLY");
	}

	@Test
	void anExtensionPastThePolicysMaximumIsRefused() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(
					new NewChangeRequest.Extension(monday.id(), Duration.ofMinutes(150), Money.of("750.00", "ETB")),
					PROVIDER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_ALLOWED_BY_POLICY));
		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(
					new NewChangeRequest.Extension(monday.id(), Duration.ofHours(1), Money.of("300.00", "ETB")),
					CUSTOMER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.REQUESTER_NOT_ALLOWED));
	}

	// --- Replacement ---

	@Test
	void aReplacementInThePlacementsTrialIsFreeAndAfterItCostsThePolicysShare() {
		AgreementView placement = this.fixtures.track(inEthiopia(() -> this.agreements
			.createFromAcceptedOffer(SchedulingFixtures.placement(this.policyKey, PLAN_START), CUSTOMER, "customer-app")));
		inEthiopia(() -> this.agreements.transition(placement.id(), AgreementEvent.START_TRIAL, STAFF, "admin-console",
				null));

		ChangeRequestView inTrial = request(new NewChangeRequest.Replacement(placement.id()), CUSTOMER);
		assertThat(inTrial.chargeOutcome()).isEqualTo(ChargeOutcome.FREE);
		ChangeRequestView applied = inEthiopia(() -> this.changeRequests.approve(inTrial.id(), STAFF, "admin-console", null));
		assertThat(applied.status()).isEqualTo(ChangeRequestStatus.APPLIED);

		// The illustrative trial is 14 days from Monday 4 September, 08:00.
		moveClockTo(Instant.parse("2028-09-18T05:00:00Z"));
		ChangeRequestView afterTrial = request(new NewChangeRequest.Replacement(placement.id()), CUSTOMER);
		assertThat(afterTrial.chargeOutcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(afterTrial.charge()).isEqualTo(Money.of("900.00", "ETB"));
	}

	// --- Scope change of a one-time order ---

	@Test
	void aOneTimeOrdersScopeChangeMovesItsOnlyVisit() {
		AgreementView order = this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
				SchedulingFixtures.oneTimeOrder(this.policyKey, LocalDate.of(2028, 9, 9), LocalTime.of(9, 0)), CUSTOMER,
				"customer-app")));
		ScheduleRule.OneTime longer = new ScheduleRule.OneTime(LocalDate.of(2028, 9, 9), LocalTime.of(9, 0),
				Duration.ofHours(6));

		ChangeRequestView requested = request(
				new NewChangeRequest.ScopeChange(order.id(), longer, Money.of("1800.00", "ETB")), CUSTOMER);
		inEthiopia(() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null));

		assertThat(occurrences(order)).singleElement()
			.satisfies(visit -> assertThat(visit.endsAt()).isEqualTo(Instant.parse("2028-09-09T12:00:00Z")));
		assertThat(agreement(order).agreedPrice()).isEqualTo(Money.of("1800.00", "ETB"));
		assertThat(agreement(order).nextSchedule()).isNotNull()
			.satisfies(next -> assertThat(next.number()).isEqualTo(2));
	}

	// --- One-time order: one visit (review M2) ---

	@Test
	void aRescheduleThenAScopeChangeLeavesAOneTimeOrderWithExactlyOneOpenVisit() {
		AgreementView order = oneTimeOrder();
		ChangeRequestView reschedule = request(
				new NewChangeRequest.Reschedule(occurrences(order).getFirst().id(), LocalDateTime.of(2028, 9, 10, 14, 0)),
				CUSTOMER);
		UUID replacement = inEthiopia(() -> this.changeRequests.approve(reschedule.id(), STAFF, "admin-console", null))
			.replacementOccurrenceId();

		ChangeRequestView scopeChange = request(new NewChangeRequest.ScopeChange(order.id(),
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 12), LocalTime.of(9, 0), Duration.ofHours(4)), null),
				CUSTOMER);
		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		List<OccurrenceView> open = occurrences(order).stream().filter(visit -> visit.status().isOpen()).toList();
		assertThat(open).singleElement()
			.satisfies(visit -> assertThat(visit.startsAt()).isEqualTo(Instant.parse("2028-09-12T06:00:00Z")));
		assertThat(occurrence(replacement).status()).isEqualTo(OccurrenceStatus.CANCELLED);
		this.fixtures.assertNoTwoOpenVisitsAtOnce(order.id());
	}

	@Test
	void aScopeChangeBackToTheSlotAOneTimeOrderWasRescheduledFromGivesTheRescheduledVisitTheNewTimes() {
		AgreementView order = oneTimeOrder();
		ChangeRequestView reschedule = request(
				new NewChangeRequest.Reschedule(occurrences(order).getFirst().id(), LocalDateTime.of(2028, 9, 10, 14, 0)),
				CUSTOMER);
		UUID replacement = inEthiopia(() -> this.changeRequests.approve(reschedule.id(), STAFF, "admin-console", null))
			.replacementOccurrenceId();

		// Back to Saturday 9 at 09:00, the original slot, for 6 hours instead of 4.
		ChangeRequestView scopeChange = request(new NewChangeRequest.ScopeChange(order.id(),
				new ScheduleRule.OneTime(LocalDate.of(2028, 9, 9), LocalTime.of(9, 0), Duration.ofHours(6)), null),
				CUSTOMER);
		inEthiopia(() -> this.changeRequests.approve(scopeChange.id(), STAFF, "admin-console", null));

		List<OccurrenceView> open = occurrences(order).stream().filter(visit -> visit.status().isOpen()).toList();
		assertThat(open).singleElement().satisfies(visit -> {
			assertThat(visit.id()).isEqualTo(replacement);
			assertThat(visit.startsAt()).isEqualTo(Instant.parse("2028-09-09T06:00:00Z"));
			assertThat(visit.endsAt()).isEqualTo(Instant.parse("2028-09-09T12:00:00Z"));
		});
		this.fixtures.assertNoTwoOpenVisitsAtOnce(order.id());
	}

	@Test
	void aRescheduleOntoTheVisitsOwnStartIsRefused() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(
					new NewChangeRequest.Reschedule(monday.id(), Objects.requireNonNull(monday.slot())), CUSTOMER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.INVALID_TIME));
	}

	@Test
	void aRescheduleOntoAnotherOpenVisitsStartIsRefused() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);
		OccurrenceView wednesday = visitOn(plan, 6);

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(
					new NewChangeRequest.Reschedule(monday.id(), Objects.requireNonNull(wednesday.slot())), CUSTOMER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.SLOT_TAKEN));
	}

	@Test
	void aRescheduleOntoAStartTakenSinceItWasRequestedIsRefusedWhenApproved() {
		AgreementView plan = plan();
		LocalDateTime thursday = LocalDateTime.of(2028, 9, 7, 10, 0);
		ChangeRequestView first = request(new NewChangeRequest.Reschedule(visitOn(plan, 4).id(), thursday), CUSTOMER);
		ChangeRequestView second = request(new NewChangeRequest.Reschedule(visitOn(plan, 6).id(), thursday), CUSTOMER);
		inEthiopia(() -> this.changeRequests.approve(first.id(), STAFF, "admin-console", null));

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.changeRequests.approve(second.id(), STAFF, "admin-console", null)))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.SLOT_TAKEN));
		assertThat(get(second.id()).status()).isEqualTo(ChangeRequestStatus.REQUESTED);
		this.fixtures.assertNoTwoOpenVisitsAtOnce(plan.id());
	}

	@Test
	void aScopeChangeOfAOneTimeOrderWhoseRescheduledVisitIsLockedIsRefused() {
		AgreementView order = oneTimeOrder();
		ChangeRequestView reschedule = request(
				new NewChangeRequest.Reschedule(occurrences(order).getFirst().id(), LocalDateTime.of(2028, 9, 10, 14, 0)),
				CUSTOMER);
		UUID replacement = inEthiopia(() -> this.changeRequests.approve(reschedule.id(), STAFF, "admin-console", null))
			.replacementOccurrenceId();
		inEthiopia(() -> this.agreements.lock(replacement, LockReason.ASSIGNED));

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(new NewChangeRequest.ScopeChange(order.id(),
					new ScheduleRule.OneTime(LocalDate.of(2028, 9, 12), LocalTime.of(9, 0), Duration.ofHours(4)), null),
					CUSTOMER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.OCCURRENCE_LOCKED));
	}

	@Test
	void aRescheduledVisitKeepsTheExtensionsItsLengthIncludes() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);
		ChangeRequestView extension = request(
				new NewChangeRequest.Extension(monday.id(), Duration.ofHours(1), Money.of("300.00", "ETB")), PROVIDER);
		inEthiopia(() -> this.changeRequests.approve(extension.id(), CUSTOMER, "customer-app", null));

		ChangeRequestView reschedule = request(
				new NewChangeRequest.Reschedule(monday.id(), LocalDateTime.of(2028, 9, 5, 9, 0)), CUSTOMER);
		OccurrenceView replacement = occurrence(
				inEthiopia(() -> this.changeRequests.approve(reschedule.id(), STAFF, "admin-console", null))
					.replacementOccurrenceId());

		assertThat(Duration.between(replacement.startsAt(), replacement.endsAt())).isEqualTo(Duration.ofHours(5));
		assertThat(replacement.extension()).isEqualTo(Duration.ofHours(1));
	}

	// --- Late decisions (review S1) ---

	@Test
	void aRequestPastItsDecisionTimeCannotBeApprovedOrDeclined() {
		AgreementView plan = plan();
		ChangeRequestView requested = request(new NewChangeRequest.Skip(visitOn(plan, 8).id()), CUSTOMER);
		// The expiry timer has not run yet (cancelled here, so it cannot race the test).
		inEthiopia(() -> this.timers.cancel(expiryTimer(requested.id()).id()));
		moveClockTo(requested.expiresAt());

		for (Runnable decision : List.<Runnable>of(
				() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null),
				() -> this.changeRequests.decline(requested.id(), STAFF, "admin-console", null))) {
			assertThatExceptionOfType(ChangeRequestRefusedException.class).isThrownBy(() -> inEthiopia(decision))
				.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.EXPIRED));
		}
		assertThat(get(requested.id()).status()).isEqualTo(ChangeRequestStatus.REQUESTED);
		assertThat(occurrence(visitOn(plan, 8).id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
	}

	@Test
	void aRescheduleApprovedAfterItsNewStartIsRefused() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);
		// Friday 1 September, 09:00: to 15:00 the same day.
		ChangeRequestView requested = request(
				new NewChangeRequest.Reschedule(monday.id(), LocalDateTime.of(2028, 9, 1, 15, 0)), CUSTOMER);
		moveClockTo(Instant.parse("2028-09-01T13:00:00Z"));

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null)))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.INVALID_TIME));
		assertThat(occurrence(monday.id()).status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(get(requested.id()).status()).isEqualTo(ChangeRequestStatus.REQUESTED);
	}

	@Test
	void aPauseApprovedLateNeverSkipsStartedVisitsAndLeavesLockedOnes() {
		AgreementView plan = activePlan();
		inEthiopia(() -> this.agreements.lock(visitOn(plan, 11).id(), LockReason.ASSIGNED));
		// Monday 4 September, 07:00: a pause from today to Friday 15.
		moveClockTo(Instant.parse("2028-09-04T04:00:00Z"));
		ChangeRequestView requested = request(
				new NewChangeRequest.Pause(plan.id(), LocalDate.of(2028, 9, 4), LocalDate.of(2028, 9, 15)), CUSTOMER);
		// Approved at 20:00: Monday's visit has happened, Wednesday's is inside the lock window.
		moveClockTo(Instant.parse("2028-09-04T17:00:00Z"));
		this.events.clear();

		inEthiopia(() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null));

		Map<Integer, OccurrenceStatus> statuses = new HashMap<>();
		for (int day : List.of(4, 6, 8, 11, 13, 15, 18)) {
			statuses.put(day, occurrence(visitOn(plan, day).id()).status());
		}
		assertThat(statuses).containsEntry(4, OccurrenceStatus.SCHEDULED)
			.containsEntry(6, OccurrenceStatus.SCHEDULED)
			.containsEntry(8, OccurrenceStatus.SKIPPED)
			.containsEntry(11, OccurrenceStatus.SCHEDULED)
			.containsEntry(13, OccurrenceStatus.SKIPPED)
			.containsEntry(15, OccurrenceStatus.SKIPPED)
			.containsEntry(18, OccurrenceStatus.SCHEDULED);
		assertThat(this.events.stream(OccurrencesGenerated.class)).singleElement().satisfies(report -> {
			assertThat(report.keptLocked()).containsExactlyInAnyOrder(visitOn(plan, 6).id(), visitOn(plan, 11).id());
			assertThat(report.cancelled()).containsExactlyInAnyOrder(visitOn(plan, 8).id(), visitOn(plan, 13).id(),
					visitOn(plan, 15).id());
		});
		assertThat(agreement(plan).status()).isEqualTo(AgreementStatus.PAUSED);
	}

	@Test
	void aPauseThatIsOverWhenApprovedIsRefused() {
		AgreementView plan = activePlan();
		moveClockTo(Instant.parse("2028-09-04T04:00:00Z"));
		ChangeRequestView requested = request(
				new NewChangeRequest.Pause(plan.id(), LocalDate.of(2028, 9, 4), LocalDate.of(2028, 9, 4)), CUSTOMER);
		moveClockTo(Instant.parse("2028-09-05T03:00:00Z"));

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null)))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.INVALID_PAUSE));
		assertThat(agreement(plan).status()).isEqualTo(AgreementStatus.ACTIVE);
	}

	// --- Adjacent pauses (review S2, S3) ---

	@Test
	void adjacentPausesKeepTheAgreementPausedWhenTheFirstEndsBeforeTheSecondStarts() {
		AgreementView plan = activePlan();
		UUID first = appliedPause(plan, 11, 13);
		UUID second = appliedPause(plan, 14, 16);

		inEthiopia(() -> this.changeRequests.startPause(first));
		inEthiopia(() -> this.changeRequests.endPause(first));
		assertThat(agreement(plan).status()).isEqualTo(AgreementStatus.PAUSED);
		inEthiopia(() -> this.changeRequests.startPause(second));
		assertThat(agreement(plan).status()).isEqualTo(AgreementStatus.PAUSED);
		inEthiopia(() -> this.changeRequests.endPause(second));
		assertThat(agreement(plan).status()).isEqualTo(AgreementStatus.ACTIVE);
	}

	@Test
	void adjacentPausesKeepTheAgreementPausedWhenTheSecondStartsBeforeTheFirstEnds() {
		AgreementView plan = activePlan();
		UUID first = appliedPause(plan, 11, 13);
		UUID second = appliedPause(plan, 14, 16);

		inEthiopia(() -> this.changeRequests.startPause(first));
		inEthiopia(() -> this.changeRequests.startPause(second));
		inEthiopia(() -> this.changeRequests.endPause(first));
		assertThat(agreement(plan).status()).isEqualTo(AgreementStatus.PAUSED);
		inEthiopia(() -> this.changeRequests.endPause(second));
		assertThat(agreement(plan).status()).isEqualTo(AgreementStatus.ACTIVE);
		assertThat(inEthiopia(() -> this.agreements.history(plan.id()))).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("AWAITING_PAYMENT", "ACTIVE", "PAUSED", "ACTIVE");
	}

	@Test
	void aPauseApprovedOnTheDayItStartsWhileTheAdjacentPauseHasNotEndedYetKeepsTheAgreementPaused() {
		AgreementView plan = activePlan();
		UUID first = appliedPause(plan, 11, 13);
		// This test runs the first pause's timers itself.
		inEthiopia(() -> this.timers.cancel(TimerTarget.of(SchedulingRecords.CHANGE_REQUEST, first),
				ChangeRequestService.PAUSE_START_ACTION));
		inEthiopia(() -> this.timers.cancel(TimerTarget.of(SchedulingRecords.CHANGE_REQUEST, first),
				ChangeRequestService.PAUSE_END_ACTION));
		moveClockTo(Instant.parse("2028-09-13T18:00:00Z"));
		ChangeRequestView requested = request(
				new NewChangeRequest.Pause(plan.id(), LocalDate.of(2028, 9, 14), LocalDate.of(2028, 9, 16)), CUSTOMER);
		inEthiopia(() -> this.changeRequests.startPause(first));
		moveClockTo(Instant.parse("2028-09-14T05:00:00Z"));

		UUID second = inEthiopia(() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null)).id();

		assertThat(get(second).status()).isEqualTo(ChangeRequestStatus.APPLIED);
		inEthiopia(() -> this.changeRequests.endPause(first));
		assertThat(agreement(plan).status()).isEqualTo(AgreementStatus.PAUSED);
		inEthiopia(() -> this.changeRequests.endPause(second));
		assertThat(agreement(plan).status()).isEqualTo(AgreementStatus.ACTIVE);
	}

	@Test
	void backToBackPausesLongerThanTheMaximumTogetherAreRefused() {
		AgreementView plan = activePlan();
		ChangeRequestView first = request(
				new NewChangeRequest.Pause(plan.id(), LocalDate.of(2028, 9, 11), LocalDate.of(2028, 9, 30)), CUSTOMER);
		inEthiopia(() -> this.changeRequests.approve(first.id(), STAFF, "admin-console", null));

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(
					new NewChangeRequest.Pause(plan.id(), LocalDate.of(2028, 10, 1), LocalDate.of(2028, 10, 10)), CUSTOMER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.INVALID_PAUSE));
	}

	// --- Prices and parties (review S6, S8) ---

	@Test
	void aPriceNotInTheAgreementsCurrencyOrFinerThanItAllowsIsRefused() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);
		ScheduleRule.Weekly sameRule = (ScheduleRule.Weekly) plan.schedule().rule();

		for (NewChangeRequest change : List.of(
				new NewChangeRequest.ScopeChange(plan.id(), sameRule, Money.of("90.00", "USD")),
				new NewChangeRequest.ScopeChange(plan.id(), sameRule, Money.of("1300.005", "ETB")))) {
			assertThatExceptionOfType(ChangeRequestRefusedException.class).isThrownBy(() -> request(change, CUSTOMER))
				.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.INVALID_PRICE));
		}
		for (Money price : List.of(Money.of("20.00", "USD"), Money.of("300.001", "ETB"))) {
			assertThatExceptionOfType(ChangeRequestRefusedException.class)
				.isThrownBy(() -> request(new NewChangeRequest.Extension(monday.id(), Duration.ofHours(1), price),
						PROVIDER))
				.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.INVALID_PRICE));
		}
		assertThat(agreement(plan).agreedPrice()).isEqualTo(SchedulingFixtures.VISIT_PRICE);
	}

	@Test
	void onlyThePayerDecidesOrRequestsAsACustomer() {
		AgreementView plan = plan();
		OccurrenceView monday = visitOn(plan, 4);

		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> request(new NewChangeRequest.Skip(visitOn(plan, 6).id()), OTHER_CUSTOMER))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_A_PARTY));
		ChangeRequestView extension = request(
				new NewChangeRequest.Extension(monday.id(), Duration.ofHours(1), Money.of("300.00", "ETB")), PROVIDER);
		assertThatExceptionOfType(ChangeRequestRefusedException.class)
			.isThrownBy(() -> inEthiopia(
					() -> this.changeRequests.approve(extension.id(), OTHER_CUSTOMER, "customer-app", null)))
			.satisfies(refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_A_PARTY));
		assertThat(get(extension.id()).status()).isEqualTo(ChangeRequestStatus.REQUESTED);
	}

	// --- Concurrency ---

	@Test
	void twoApprovalsOfOneRequestRacingApplyItOnce() throws Exception {
		AgreementView plan = plan();
		OccurrenceView wednesday = visitOn(plan, 6);
		ChangeRequestView requested = request(new NewChangeRequest.Skip(wednesday.id()), CUSTOMER);
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);

		// The first approver reads the request; the second approves it and commits meanwhile.
		Throwable loser = catchThrowable(() -> inEthiopia(() -> transaction.executeWithoutResult(status -> {
			var request = this.changeRequests.entity(requested.id());
			Thread other = Thread.ofPlatform().start(() -> inEthiopia(
					() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", "second approver")));
			try {
				other.join();
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			this.changeRequests.transition(request, ChangeRequestEvent.APPROVE, STAFF, "admin-console",
					"first approver");
			this.changeRequests.transition(request, ChangeRequestEvent.APPLY, ChangeRequestService.APPLIER,
					"admin-console", null);
		})));

		assertThat(loser).as("the approval that lost the race").isNotNull();
		assertThat(get(requested.id()).status()).isEqualTo(ChangeRequestStatus.APPLIED);
		assertThat(inEthiopia(() -> this.changeRequests.history(requested.id())))
			.extracting(StatusHistoryEntry::event, StatusHistoryEntry::reason)
			.containsExactly(tuple("REQUEST", null), tuple("APPROVE", "second approver"), tuple("APPLY", null));
		assertThat(inEthiopia(() -> this.agreements.occurrenceHistory(wednesday.id())))
			.extracting(StatusHistoryEntry::newStatus)
			.containsExactly("SCHEDULED", "SKIPPED");
	}

	// --- Helpers ---

	private AgreementView plan() {
		return this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
				SchedulingFixtures.fourWeekPlan(this.policyKey, PLAN_START, HolidayRule.KEEP), CUSTOMER, "customer-app")));
	}

	private AgreementView oneTimeOrder() {
		return this.fixtures.track(inEthiopia(() -> this.agreements.createFromAcceptedOffer(
				SchedulingFixtures.oneTimeOrder(this.policyKey, LocalDate.of(2028, 9, 9), LocalTime.of(9, 0)), CUSTOMER,
				"customer-app")));
	}

	private AgreementView activePlan() {
		AgreementView plan = plan();
		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.CONFIRM_PAYMENT, STAFF, "admin-console",
				null));
		return plan;
	}

	/** Requests and approves a pause of September days; its timers are not yet due. */
	private UUID appliedPause(AgreementView plan, int fromDay, int toDay) {
		ChangeRequestView pause = request(new NewChangeRequest.Pause(plan.id(), LocalDate.of(2028, 9, fromDay),
				LocalDate.of(2028, 9, toDay)), CUSTOMER);
		return inEthiopia(() -> this.changeRequests.approve(pause.id(), STAFF, "admin-console", null)).id();
	}

	private ChangeRequestView request(NewChangeRequest change, Actor actor) {
		return inEthiopia(() -> this.changeRequests.request(change, actor, "customer-app", null));
	}

	private ChangeRequestView get(UUID changeRequestId) {
		return inEthiopia(() -> this.changeRequests.get(changeRequestId));
	}

	private AgreementView agreement(AgreementView agreement) {
		return inEthiopia(() -> this.agreements.get(agreement.id()));
	}

	private List<OccurrenceView> occurrences(AgreementView agreement) {
		return inEthiopia(() -> this.agreements.occurrences(agreement.id()));
	}

	private OccurrenceView occurrence(UUID occurrenceId) {
		return inEthiopia(() -> this.agreements.occurrence(occurrenceId));
	}

	private OccurrenceView visitOn(AgreementView agreement, int dayOfSeptember) {
		Map<LocalDate, OccurrenceView> byDate = occurrences(agreement).stream()
			.filter(visit -> visit.slot() != null)
			.collect(Collectors.toMap(visit -> visit.slot().toLocalDate(), Function.identity()));
		return byDate.get(LocalDate.of(2028, 9, dayOfSeptember));
	}

	private Timer expiryTimer(UUID changeRequestId) {
		return pauseTimer(changeRequestId, ChangeRequestService.EXPIRE_ACTION);
	}

	private Timer pauseTimer(UUID changeRequestId, String action) {
		return inEthiopia(
				() -> this.timers.findByTarget(TimerTarget.of(SchedulingRecords.CHANGE_REQUEST, changeRequestId)))
			.stream()
			.filter(timer -> timer.action().equals(action))
			.findFirst()
			.orElseThrow();
	}

}
