package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.ADDIS_ABABA;
import static com.homeservice.api.billing.BillingFixtures.GATEWAY;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.communications.DeliveryStatus;
import com.homeservice.api.communications.NotificationChannel;
import com.homeservice.api.communications.NotificationService;
import com.homeservice.api.communications.NotificationView;
import com.homeservice.api.communications.Recipient;
import com.homeservice.api.communications.channel.FakeSmsAdapter;
import com.homeservice.api.communications.channel.OutboundMessage;
import com.homeservice.api.communications.directory.FakeRecipientDirectory;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * Plan P1.R1's "done when": over a simulated 8 weeks, a plan with 4-week cycles issues two cycle
 * invoices, sends the payment reminders, pauses its visits when one invoice stays unpaid past the
 * grace period, and resumes them on payment (Design §4.1, §4.3, §6.3, §10.11).
 * <p>
 * With the illustrative configuration (application.yaml): 28-day cycles, a cycle invoiced 7 days
 * before it starts, due 72 hours after it is issued (or at its first visit, if sooner), reminders 48
 * and 24 hours before the due date, and a grace period of 48 hours. The plan has visits on Monday,
 * Wednesday and Friday at 09:00 in Addis Ababa, for 8 weeks from Monday 9 July 2029: two cycles of
 * 12 visits, the second from Monday 6 August. The clock moves from timer to timer, so each step
 * fires the timers it names and no others.
 */
@IntegrationTest
class RecurringPlanCyclesIntegrationTest {

	/** A Monday morning, a week before the plan starts. */
	static final Instant NOW = Instant.parse("2029-07-02T06:00:00Z");

	static final LocalDate PLAN_STARTS = LocalDate.of(2029, 7, 9);

	static final LocalDate SECOND_CYCLE = LocalDate.of(2029, 8, 6);

	static final Duration TIMEOUT = Duration.ofSeconds(30);

	/** Promotions' listener that grants the credit for held visits (HeldVisitCredits). */
	static final String CREDITS_CONSUMER = "promotions.held-visit-credits";

	/** The expiry of guarantee credit in Ethiopia, which held-visit credit takes for now (ILLUSTRATIVE). */
	static final Duration CREDIT_EXPIRY = Duration.ofDays(90);

	@Autowired
	AgreementService agreements;

	@Autowired
	BillingService billing;

	@Autowired
	InvoiceService invoices;

	@Autowired
	NotificationService notifications;

	@Autowired
	FakeSmsAdapter sms;

	@Autowired
	BillingEventRecorder recorder;

	@Autowired
	ProcessedEvents processed;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	ApplicationEventPublisher publisher;

	@Autowired
	TestClock clock;

	BillingFixtures fixtures;

	UUID planId;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new BillingFixtures(this.agreements, this.jdbc);
	}

	@AfterEach
	void tearDown() {
		try {
			this.fixtures.deleteCreated();
		}
		finally {
			deleteReminders();
			this.clock.useSystemTime();
		}
	}

	@Test
	void overEightWeeksAPlanIsInvoicedPerCycleRemindedPausedWhenUnpaidAndResumedOnPayment() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 8);
		this.planId = plan.id();
		inEthiopia(() -> this.billing.startBilling(plan.id(), "customer-app"));

		// Cycle 1 (9 July to 5 August): invoiced at once, due 72 hours later, reminded twice.
		InvoiceView first = periodInvoices(plan).getFirst();
		assertThat(first.total()).isEqualTo(Money.of("15000.00", "ETB"));
		assertThat(first.dueAt()).isEqualTo(NOW.plus(Duration.ofHours(72)));
		step(first.dueAt().minus(Duration.ofHours(48)).plusSeconds(1));
		assertReminded(first, 1, plan);
		step(first.dueAt().minus(Duration.ofHours(24)).plusSeconds(1));
		assertReminded(first, 2, plan);
		pay(first, first.balance());
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.agreements.get(plan.id())).status() == AgreementStatus.ACTIVE);

		// An extra charge that stays unpaid past its grace period holds no visit: only a cycle does.
		step(Instant.parse("2029-07-20T06:00:00Z"));
		InvoiceView extra = inEthiopia(() -> {
			InvoiceView draft = this.invoices.createDraft(plan.id(),
					List.of(NewInvoiceLine.of(InvoiceItem.LATE_CANCELLATION_FEE, Money.of("125.00", "ETB"))), STAFF,
					"admin-console");
			return this.invoices.issue(draft.id(), STAFF, "admin-console");
		});
		step(extra.overdueAt().plusSeconds(1));
		awaitStatus(extra, InvoiceStatus.OVERDUE);
		awaitHoldDecided(extra, InvoiceStatus.OVERDUE);
		assertThat(hold(plan)).isNull();

		// Cycle 2 (6 August to 2 September): invoiced 7 days before it starts, at midnight in Addis Ababa.
		step(SECOND_CYCLE.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 2);
		InvoiceView second = periodInvoices(plan).getLast();
		assertThat(second.periodNumber()).isEqualTo(1);
		assertThat(second.periodStartsOn()).isEqualTo(SECOND_CYCLE);
		assertThat(second.total()).isEqualTo(Money.of("15000.00", "ETB"));
		step(second.dueAt().minus(Duration.ofHours(48)).plusSeconds(1));
		assertReminded(second, 1, plan);
		step(second.dueAt().minus(Duration.ofHours(24)).plusSeconds(1));
		assertReminded(second, 2, plan);

		// Due and unpaid, but within the grace period: the visits go ahead.
		step(second.dueAt().plusSeconds(1));
		awaitStatus(second, InvoiceStatus.DUE);
		assertThat(hold(plan)).isNull();
		assertThat(openVisitsFrom(plan, SECOND_CYCLE)).isNotEmpty();
		// A reminder delivered late (a resubmitted event) says nothing once the due time has passed.
		InvoicePaymentReminderDue late = new InvoicePaymentReminderDue(UuidV7.next(), BillingFixtures.ETHIOPIA,
				second.id(), plan.id(), 2, second.dueAt());
		inEthiopia(() -> this.transactions.executeWithoutResult(status -> this.publisher.publishEvent(late)));
		await().during(Duration.ofSeconds(3))
			.atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.notifications.find(late.eventId(), PaymentReminderNotices.TYPE,
					Recipient.customer(PAYER)))
				.isEmpty());

		// Unpaid past the grace period: every visit from the unpaid cycle on pauses. (The step before
		// lets the day's generation run first, so it does not run together with the hold.)
		step(second.overdueAt().minus(Duration.ofDays(1)).plusSeconds(2));
		step(second.overdueAt().plusSeconds(1));
		awaitStatus(second, InvoiceStatus.OVERDUE);
		await().atMost(TIMEOUT).until(() -> SECOND_CYCLE.equals(hold(plan)));
		awaitHoldDecided(second, InvoiceStatus.OVERDUE);
		AgreementView held = inEthiopia(() -> this.agreements.get(plan.id()));
		assertThat(held.status()).as("an overdue invoice is a badge, not the plan's status (Design §8.5)")
			.isEqualTo(AgreementStatus.ACTIVE);
		assertThat(openVisitsFrom(plan, SECOND_CYCLE)).isEmpty();
		List<OccurrenceView> paused = visitsFrom(plan, SECOND_CYCLE);
		assertThat(paused).isNotEmpty().allSatisfy(visit -> {
			assertThat(visit.status()).isEqualTo(OccurrenceStatus.SKIPPED);
			assertThat(visit.slot()).as("it keeps its row and slot").isNotNull();
			assertThat(inEthiopia(() -> this.agreements.occurrenceHistory(visit.id())).getLast().reason())
				.isEqualTo("unpaid-hold");
		});
		// The paid cycle's visits are not touched (nobody staffed or completed them in this test).
		assertThat(visitsBefore(plan, SECOND_CYCLE)).hasSize(12)
			.allSatisfy(visit -> assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED));

		// Paying another invoice of the plan brings nothing back while the cycle is still unpaid.
		step(Instant.parse("2029-08-05T06:00:00Z"));
		pay(extra, extra.balance());
		awaitStatus(extra, InvoiceStatus.PAID);
		awaitHoldDecided(extra, InvoiceStatus.PAID);
		assertThat(hold(plan)).isEqualTo(SECOND_CYCLE);
		assertThat(openVisitsFrom(plan, SECOND_CYCLE)).isEmpty();

		// Paying the cycle on Wednesday 8 August at 10:00 resumes the visits after the 48-hour lock
		// window; Monday's and Wednesday's, whose time passed while the plan was on hold, stay skipped,
		// and so does Friday's, inside the window (no unstaffed visit comes back at the last minute).
		Instant paidAt = LocalDate.of(2029, 8, 8).atTime(LocalTime.of(10, 0)).atZone(ADDIS_ABABA).toInstant();
		step(paidAt);
		pay(second, second.balance());
		await().atMost(TIMEOUT).until(() -> hold(plan) == null);
		awaitHoldDecided(second, InvoiceStatus.PAID);
		List<OccurrenceView> resumed = openVisitsFrom(plan, SECOND_CYCLE);
		// Monday 13 August to Friday 31 August: 9 visits, the held ones restored (the same rows),
		// and none twice.
		Instant windowEnds = paidAt.plus(Duration.ofHours(48));
		assertThat(resumed).extracting(OccurrenceView::id)
			.containsAll(paused.stream().filter(visit -> visit.startsAt().isAfter(windowEnds)).map(OccurrenceView::id).toList());
		assertThat(resumed).extracting(visit -> visit.localStart().toLocalDate()).doesNotHaveDuplicates();
		assertThat(resumed).filteredOn(visit -> paused.stream().anyMatch(skipped -> skipped.id().equals(visit.id())))
			.isNotEmpty()
			.allSatisfy(visit -> assertThat(inEthiopia(() -> this.agreements.occurrenceHistory(visit.id())).getLast()
				.reason()).isEqualTo("unpaid-hold-released"));
		assertThat(resumed).hasSize(9).allSatisfy(visit -> {
			assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
			assertThat(visit.startsAt()).isAfter(windowEnds);
			assertThat(visit.localStart().toLocalTime()).isEqualTo(LocalTime.of(9, 0));
		});
		assertThat(resumed.getFirst().localStart().toLocalDate()).isEqualTo(LocalDate.of(2029, 8, 13));
		assertThat(visitsFrom(plan, SECOND_CYCLE))
			.filteredOn(visit -> visit.localStart().toLocalDate().equals(LocalDate.of(2029, 8, 10)))
			.singleElement()
			.satisfies(friday10 -> {
				assertThat(friday10.status()).as("inside the lock window").isEqualTo(OccurrenceStatus.SKIPPED);
				assertThat(friday10.heldUnpaid()).isTrue();
			});
		assertThat(resumed.getLast().localStart().toLocalDate()).isEqualTo(LocalDate.of(2029, 8, 31));
		assertThat(visitsFrom(plan, SECOND_CYCLE)).filteredOn(visit -> visit.startsAt().isBefore(paidAt))
			.extracting(visit -> visit.localStart().toLocalDate())
			.containsExactly(LocalDate.of(2029, 8, 6), LocalDate.of(2029, 8, 8));
		assertThat(visitsFrom(plan, SECOND_CYCLE)).filteredOn(visit -> visit.startsAt().isBefore(paidAt))
			.allSatisfy(visit -> assertThat(visit.status()).isEqualTo(OccurrenceStatus.SKIPPED));

		// Eight weeks on: two cycle invoices, and the schedule has ended (no third cycle).
		step(PLAN_STARTS.plusWeeks(8).atStartOfDay(ADDIS_ABABA).toInstant());
		await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).until(() -> true);
		assertThat(periodInvoices(plan)).extracting(InvoiceView::periodNumber).containsExactly(0, 1);
		assertThat(periodInvoices(plan)).allSatisfy(invoice -> assertThat(invoice.status()).isEqualTo(InvoiceStatus.PAID));
		BillingScheduleView schedule = inEthiopia(() -> this.billing.findSchedule(plan.id())).orElseThrow();
		assertThat(schedule.endedAt()).isNotNull();

		// A schedule pointed back at a cycle already invoiced, and its issue timer run again (a retried
		// run), does not invoice that cycle a second time.
		this.jdbc.sql("UPDATE billing_schedules SET next_period = 1, ended_at = NULL, next_issue_at = NULL WHERE id = :id")
			.param("id", schedule.id())
			.update();
		inEthiopia(() -> this.billing.issuePeriod(schedule.id(), 1));
		assertThat(periodInvoices(plan)).extracting(InvoiceView::periodNumber).containsExactly(0, 1);
		assertThat(inEthiopia(() -> this.billing.findSchedule(plan.id())).orElseThrow().endedAt()).isNotNull();
	}

	/** The first invoice is the first payment: overdue, it holds no visit (the agreement waits for it). */
	@Test
	void anOverdueFirstInvoiceHoldsNoVisit() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 8);
		this.planId = plan.id();
		inEthiopia(() -> this.billing.startBilling(plan.id(), "customer-app"));
		InvoiceView first = periodInvoices(plan).getFirst();
		step(first.overdueAt().minus(Duration.ofDays(1)).plusSeconds(2));
		step(first.overdueAt().plusSeconds(1));
		awaitStatus(first, InvoiceStatus.OVERDUE);
		awaitHoldDecided(first, InvoiceStatus.OVERDUE);
		assertThat(hold(plan)).isNull();
		assertThat(visitsFrom(plan, PLAN_STARTS)).isNotEmpty()
			.noneSatisfy(visit -> assertThat(visit.status()).isEqualTo(OccurrenceStatus.SKIPPED));
	}

	/**
	 * No cycle is invoiced while the plan is on hold; releasing the hold invoices the current one
	 * (decided by the owner, 2027-01-01, PR #128 open question 6).
	 */
	@Test
	void noCycleIsInvoicedWhileThePlanIsOnHoldAndTheCurrentOneIsOnRelease() {
		// Twelve weeks: cycles from 9 July, 6 August and 3 September.
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 12);
		this.planId = plan.id();
		inEthiopia(() -> this.billing.startBilling(plan.id(), "customer-app"));
		InvoiceView first = periodInvoices(plan).getFirst();
		pay(first, first.balance());
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.agreements.get(plan.id())).status() == AgreementStatus.ACTIVE);

		step(SECOND_CYCLE.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 2);
		InvoiceView second = periodInvoices(plan).getLast();
		step(second.overdueAt().minus(Duration.ofDays(1)).plusSeconds(2));
		step(second.overdueAt().plusSeconds(1));
		awaitStatus(second, InvoiceStatus.OVERDUE);
		awaitHoldDecided(second, InvoiceStatus.OVERDUE);
		assertThat(hold(plan)).isEqualTo(SECOND_CYCLE);

		// The third cycle's issue time passes while the plan is on hold: nothing is invoiced.
		LocalDate thirdCycle = SECOND_CYCLE.plusDays(28);
		step(thirdCycle.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 2);

		pay(second, second.balance());
		awaitStatus(second, InvoiceStatus.PAID);
		awaitHoldDecided(second, InvoiceStatus.PAID);
		assertThat(hold(plan)).isNull();
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 3);
		InvoiceView third = periodInvoices(plan).getLast();
		assertThat(third.periodNumber()).isEqualTo(2);
		assertThat(third.periodStartsOn()).isEqualTo(thirdCycle);
		assertThat(third.status()).isEqualTo(InvoiceStatus.ISSUED);
	}

	/**
	 * Review of PR #128: the hold on cycle 2 is released in the last week of cycle 3 (Tuesday 25
	 * September at 12:00). The catch-up invoices cycle 3 only for its two visits still ahead
	 * (Wednesday 26 and Friday 28 September) at the per-visit price, due by the first of them, and
	 * cycle 4 (whose issue time passed too) in full. When both stay unpaid past their grace
	 * periods, the hold is from the earlier cycle's first day.
	 */
	@Test
	void aReleaseLateInACycleInvoicesOnlyTheVisitsItHasLeftAndTheNextCycle() {
		// Sixteen weeks: cycles from 9 July, 6 August, 3 September and 1 October.
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 16);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		LocalDate third = SECOND_CYCLE.plusDays(28);
		LocalDate fourth = third.plusDays(28);
		step(third.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		step(fourth.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		assertThat(periodInvoices(plan)).hasSize(2);

		Instant releasedAt = LocalDate.of(2029, 9, 25).atTime(12, 0).atZone(ADDIS_ABABA).toInstant();
		step(releasedAt);
		pay(second, second.balance());
		awaitHoldDecided(second, InvoiceStatus.PAID);
		assertThat(hold(plan)).isNull();
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 4);
		InvoiceView thirdInvoice = period(plan, 2);
		InvoiceView fourthInvoice = period(plan, 3);
		assertThat(thirdInvoice.total()).isEqualTo(Money.of("2500.00", "ETB"));
		assertThat(thirdInvoice.dueAt())
			.isEqualTo(LocalDate.of(2029, 9, 26).atTime(9, 0).atZone(ADDIS_ABABA).toInstant());
		assertThat(fourthInvoice.total()).isEqualTo(Money.of("15000.00", "ETB"));
		assertThat(fourthInvoice.dueAt()).isEqualTo(releasedAt.plus(Duration.ofHours(72)));

		step(thirdInvoice.overdueAt().plusSeconds(1));
		awaitStatus(thirdInvoice, InvoiceStatus.OVERDUE);
		awaitHoldDecided(thirdInvoice, InvoiceStatus.OVERDUE);
		assertThat(hold(plan)).isEqualTo(third);
		step(fourthInvoice.overdueAt().plusSeconds(1));
		awaitStatus(fourthInvoice, InvoiceStatus.OVERDUE);
		awaitHoldDecided(fourthInvoice, InvoiceStatus.OVERDUE);
		assertThat(hold(plan)).as("two cycles overdue: the earlier one's first day").isEqualTo(third);
	}

	/**
	 * Review of PR #128: a visit held inside the lock window when the hold is released stays
	 * skipped, and the catch-up does not charge it. Cycle 3 is invoiced on an early release (Friday
	 * 7 September) for its 9 visits left, goes overdue in turn, and holds the plan again, with the
	 * first visits of cycle 4 already generated; released on Sunday 30 September at 12:00, Monday 1
	 * October's visit is inside the window, so cycle 4 charges its 11 other visits.
	 */
	@Test
	void theCatchUpDoesNotChargeAVisitThatStaysHeldInsideTheLockWindow() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 16);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		LocalDate third = SECOND_CYCLE.plusDays(28);
		LocalDate fourth = third.plusDays(28);
		step(third.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		step(LocalDate.of(2029, 9, 7).atTime(12, 0).atZone(ADDIS_ABABA).toInstant());
		pay(second, second.balance());
		awaitHoldDecided(second, InvoiceStatus.PAID);
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 3);
		InvoiceView thirdInvoice = period(plan, 2);
		assertThat(thirdInvoice.total()).as("Monday 10 to Friday 28 September").isEqualTo(Money.of("11250.00", "ETB"));
		assertThat(thirdInvoice.dueAt())
			.isEqualTo(LocalDate.of(2029, 9, 10).atTime(9, 0).atZone(ADDIS_ABABA).toInstant());

		step(thirdInvoice.overdueAt().minus(Duration.ofDays(1)).plusSeconds(2));
		step(thirdInvoice.overdueAt().plusSeconds(1));
		awaitStatus(thirdInvoice, InvoiceStatus.OVERDUE);
		awaitHoldDecided(thirdInvoice, InvoiceStatus.OVERDUE);
		assertThat(hold(plan)).isEqualTo(third);
		OccurrenceView october1 = visitsFrom(plan, fourth).getFirst();
		assertThat(october1.localStart().toLocalDate()).isEqualTo(fourth);
		assertThat(october1.heldUnpaid()).isTrue();
		step(fourth.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		assertThat(periodInvoices(plan)).hasSize(3);

		Instant releasedAt = LocalDate.of(2029, 9, 30).atTime(12, 0).atZone(ADDIS_ABABA).toInstant();
		step(releasedAt);
		pay(thirdInvoice, inEthiopia(() -> this.invoices.get(thirdInvoice.id())).balance());
		awaitHoldDecided(thirdInvoice, InvoiceStatus.PAID);
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 4);
		assertThat(inEthiopia(() -> this.agreements.occurrence(october1.id()))).satisfies(visit -> {
			assertThat(visit.status()).as("inside the lock window").isEqualTo(OccurrenceStatus.SKIPPED);
			assertThat(visit.heldUnpaid()).isTrue();
		});
		InvoiceView fourthInvoice = period(plan, 3);
		assertThat(fourthInvoice.total()).as("Wednesday 3 to Friday 26 October").isEqualTo(Money.of("13750.00", "ETB"));
		assertThat(fourthInvoice.dueAt())
			.isEqualTo(LocalDate.of(2029, 10, 3).atTime(9, 0).atZone(ADDIS_ABABA).toInstant());
	}

	/** Released after the current cycle's last visit: that cycle is not invoiced, the next one is. */
	@Test
	void aReleaseAfterTheCyclesLastVisitInvoicesOnlyTheNextCycle() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 16);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		LocalDate third = SECOND_CYCLE.plusDays(28);
		step(third.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		step(third.plusDays(21).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		// Saturday 29 September: cycle 3's last visit was on Friday.
		step(LocalDate.of(2029, 9, 29).atTime(12, 0).atZone(ADDIS_ABABA).toInstant());
		pay(second, second.balance());
		awaitHoldDecided(second, InvoiceStatus.PAID);
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 3);
		await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).until(() -> true);
		assertThat(periodInvoices(plan)).extracting(InvoiceView::periodNumber).containsExactly(0, 1, 3);
		assertThat(period(plan, 3).total()).isEqualTo(Money.of("15000.00", "ETB"));
	}

	/** An overdue cycle invoice written off ends the hold (decided by the owner, 2027-01-01, question 3). */
	@Test
	void aWrittenOffCycleInvoiceEndsTheHold() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 8);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		inEthiopia(() -> this.invoices.writeOff(second.id(), STAFF, "admin-console", "uncollectable"));
		awaitHoldDecided(second, InvoiceStatus.WRITTEN_OFF);
		assertThat(hold(plan)).isNull();
		assertThat(openVisitsFrom(plan, SECOND_CYCLE)).hasSize(12);
	}

	/** An overdue cycle invoice voided by credit ends the hold (decided by the owner, 2027-01-01, question 3). */
	@Test
	void aCycleInvoiceVoidedByCreditEndsTheHold() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 8);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		inEthiopia(() -> this.invoices.issueCreditNote(second.id(), CreditNoteReason.GOODWILL, second.balance(), STAFF,
				"admin-console"));
		awaitStatus(second, InvoiceStatus.VOID);
		awaitHoldDecided(second, InvoiceStatus.VOID);
		assertThat(hold(plan)).isNull();
		assertThat(openVisitsFrom(plan, SECOND_CYCLE)).hasSize(12);
	}

	// --- Service credit for paid visits the hold took away (Plan P1.R1-3) ---

	/**
	 * Decided by the owner, 2027-01-01 (PR #128, open question 2): paid on Wednesday 8 August at
	 * 10:00, the overdue cycle's visits of Monday 6 and Wednesday 8 August (their time passed) and
	 * Friday 10 August (inside the lock window) were paid for and never delivered: each gets one
	 * HELD_VISIT credit of the per-visit price, ETB 1,250.00. The restored visits get none. The event
	 * delivered again, published again for the same visits, or the hold worked out again, grants
	 * nothing more.
	 */
	@Test
	void thePaidVisitsTheHoldTookAwayAreCreditedOnceEachAtThePerVisitPrice() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 8);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		Instant paidAt = LocalDate.of(2029, 8, 8).atTime(LocalTime.of(10, 0)).atZone(ADDIS_ABABA).toInstant();
		step(paidAt);
		pay(second, second.balance());
		awaitHoldDecided(second, InvoiceStatus.PAID);
		assertThat(hold(plan)).isNull();

		List<UUID> missed = List.of(visitOn(plan, LocalDate.of(2029, 8, 6)), visitOn(plan, LocalDate.of(2029, 8, 8)),
				visitOn(plan, LocalDate.of(2029, 8, 10)));
		List<Credit> credits = heldVisitCredits(plan);
		assertThat(credits).extracting(Credit::visit).containsExactlyInAnyOrderElementsOf(missed);
		BillingScheduleView schedule = inEthiopia(() -> this.billing.findSchedule(plan.id())).orElseThrow();
		assertThat(schedule.unitPrice()).isEqualTo(BillingFixtures.VISIT_PRICE);
		assertThat(credits).allSatisfy(credit -> {
			assertThat(credit.amount()).isEqualByComparingTo(new BigDecimal("1250.00"));
			assertThat(credit.currency()).isEqualTo("ETB");
			assertThat(credit.status()).isEqualTo("ACTIVE");
			assertThat(credit.expiresAt()).isEqualTo(paidAt.plus(CREDIT_EXPIRY));
		});
		assertThat(this.recorder.heldVisitCreditsFor(plan.id())).singleElement()
			.satisfies(event -> assertThat(event.customerId()).isEqualTo(PAYER));

		// Delivered again, published again for the same visits, the hold worked out again: one credit each.
		HeldVisitsCreditDue first = this.recorder.heldVisitCreditsFor(plan.id()).getFirst();
		inEthiopia(() -> this.transactions.executeWithoutResult(status -> this.publisher.publishEvent(first)));
		inEthiopia(() -> this.transactions.executeWithoutResult(status -> this.publisher.publishEvent(
				new HeldVisitsCreditDue(UuidV7.next(), BillingFixtures.ETHIOPIA, plan.id(), PAYER, first.occurrenceIds()))));
		inEthiopia(() -> this.billing.holdUnpaidVisits(plan.id()));
		assertThat(this.recorder.heldVisitCreditsFor(plan.id())).hasSize(4);
		assertThat(heldVisitCredits(plan)).containsExactlyInAnyOrderElementsOf(credits);
	}

	/** A held cycle written off was never paid for: its missed visits get no credit (owner decision 3). */
	@Test
	void aWrittenOffCycleGetsNoCreditForTheVisitsTheHoldTookAway() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 8);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		step(LocalDate.of(2029, 8, 8).atTime(LocalTime.of(10, 0)).atZone(ADDIS_ABABA).toInstant());
		inEthiopia(() -> this.invoices.writeOff(second.id(), STAFF, "admin-console", "uncollectable"));
		awaitHoldDecided(second, InvoiceStatus.WRITTEN_OFF);
		assertNoCreditForTheMissedVisits(plan);
	}

	/** A held cycle voided by credit was never paid for: its missed visits get no credit. */
	@Test
	void aVoidedCycleGetsNoCreditForTheVisitsTheHoldTookAway() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 8);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		step(LocalDate.of(2029, 8, 8).atTime(LocalTime.of(10, 0)).atZone(ADDIS_ABABA).toInstant());
		inEthiopia(() -> this.invoices.issueCreditNote(second.id(), CreditNoteReason.GOODWILL, second.balance(), STAFF,
				"admin-console"));
		awaitStatus(second, InvoiceStatus.VOID);
		awaitHoldDecided(second, InvoiceStatus.VOID);
		assertNoCreditForTheMissedVisits(plan);
	}

	/**
	 * A cycle invoiced after a visit was held did not pay for it. Held from cycle 2 and released on
	 * Friday 7 September: cycle 2's 12 visits, all missed, are credited, Friday 31 August too,
	 * which entered the generation horizon only during the hold and is recorded held on release.
	 * Cycle 3's visits of 3, 5 and 7 September passed during the hold, so they are recorded held
	 * too, but cycle 3 is invoiced on that release only for the visits after it. Cycle 3, invoiced then,
	 * goes overdue and holds the plan again on Wednesday 12 September; paid on Sunday 30 September
	 * at 12:00, its 6 visits from Monday 17 September on, all passed, are credited. Monday 1 October
	 * stays held inside the lock window, but cycle 4 was invoiced on that release, after the visit
	 * was held, and left it out: paying cycle 4 credits nothing for it.
	 */
	@Test
	void aCycleInvoicedAfterAVisitWasHeldDidNotPayForIt() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 16);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		LocalDate third = SECOND_CYCLE.plusDays(28);
		LocalDate fourth = third.plusDays(28);
		step(third.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		step(LocalDate.of(2029, 9, 7).atTime(12, 0).atZone(ADDIS_ABABA).toInstant());
		pay(second, second.balance());
		awaitHoldDecided(second, InvoiceStatus.PAID);
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 3);
		List<UUID> secondCycle = visitsFrom(plan, SECOND_CYCLE).stream()
			.filter(visit -> visit.localStart().toLocalDate().isBefore(third))
			.map(OccurrenceView::id)
			.toList();
		assertThat(secondCycle).hasSize(12);
		assertThat(heldVisitCredits(plan)).extracting(Credit::visit).containsExactlyInAnyOrderElementsOf(secondCycle);
		List<UUID> thirdCycleBeforeRelease = List.of(LocalDate.of(2029, 9, 3), LocalDate.of(2029, 9, 5),
				LocalDate.of(2029, 9, 7)).stream().map(date -> visitOn(plan, date)).toList();
		assertThat(thirdCycleBeforeRelease).allSatisfy(visit -> assertThat(inEthiopia(() -> this.agreements.occurrence(visit)))
			.satisfies(held -> {
				assertThat(held.status()).isEqualTo(OccurrenceStatus.SKIPPED);
				assertThat(held.heldUnpaid()).isTrue();
			}));

		InvoiceView thirdInvoice = period(plan, 2);
		step(thirdInvoice.overdueAt().minus(Duration.ofDays(1)).plusSeconds(2));
		step(thirdInvoice.overdueAt().plusSeconds(1));
		awaitStatus(thirdInvoice, InvoiceStatus.OVERDUE);
		awaitHoldDecided(thirdInvoice, InvoiceStatus.OVERDUE);
		step(fourth.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		step(LocalDate.of(2029, 9, 30).atTime(12, 0).atZone(ADDIS_ABABA).toInstant());
		pay(thirdInvoice, inEthiopia(() -> this.invoices.get(thirdInvoice.id())).balance());
		awaitHoldDecided(thirdInvoice, InvoiceStatus.PAID);
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 4);
		List<UUID> thirdCycle = List.of(LocalDate.of(2029, 9, 17), LocalDate.of(2029, 9, 19), LocalDate.of(2029, 9, 21),
				LocalDate.of(2029, 9, 24), LocalDate.of(2029, 9, 26), LocalDate.of(2029, 9, 28))
			.stream()
			.map(date -> visitOn(plan, date))
			.toList();
		List<UUID> expected = new java.util.ArrayList<>(secondCycle);
		expected.addAll(thirdCycle);
		assertThat(heldVisitCredits(plan)).extracting(Credit::visit).containsExactlyInAnyOrderElementsOf(expected);
		UUID october1 = visitOn(plan, fourth);
		assertThat(inEthiopia(() -> this.agreements.occurrence(october1)).heldUnpaid()).isTrue();

		InvoiceView fourthInvoice = period(plan, 3);
		pay(fourthInvoice, fourthInvoice.balance());
		awaitHoldDecided(fourthInvoice, InvoiceStatus.PAID);
		assertThat(heldVisitCredits(plan)).extracting(Credit::visit)
			.containsExactlyInAnyOrderElementsOf(expected)
			.doesNotContain(october1)
			.doesNotContainAnyElementsOf(thirdCycleBeforeRelease);
		assertThat(heldVisitCredits(plan)).extracting(Credit::amount)
			.allSatisfy(amount -> assertThat(amount).isEqualByComparingTo(new BigDecimal("1250.00")));
	}

	/**
	 * A cycle invoice paid after the hold ended, not overdue when it ended, pays for its visit that
	 * the hold took away: credited on that payment. Released on Tuesday 25 September, the plan is
	 * invoiced for cycle 3's last visits and all of cycle 4; cycle 3 goes overdue and holds the
	 * plan, cycle 4's visits included. Cycle 3 is paid on Sunday 30 September at 10:00, while cycle 4
	 * is due but not overdue: the hold ends, Monday 1 October stays held inside the lock window, and
	 * nothing is credited for it yet. Paying cycle 4 then credits it.
	 */
	@Test
	void aCycleInvoicePaidAfterTheHoldEndedCreditsTheVisitItPaidFor() {
		AgreementView plan = this.fixtures.plan(PLAN_STARTS, 16);
		this.planId = plan.id();
		InvoiceView second = heldOnTheSecondCycle(plan);
		LocalDate third = SECOND_CYCLE.plusDays(28);
		LocalDate fourth = third.plusDays(28);
		step(third.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		step(fourth.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		step(LocalDate.of(2029, 9, 25).atTime(12, 0).atZone(ADDIS_ABABA).toInstant());
		pay(second, second.balance());
		awaitHoldDecided(second, InvoiceStatus.PAID);
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 4);
		List<UUID> secondCycle = visitsFrom(plan, SECOND_CYCLE).stream()
			.filter(visit -> visit.localStart().toLocalDate().isBefore(third))
			.map(OccurrenceView::id)
			.toList();
		assertThat(heldVisitCredits(plan)).extracting(Credit::visit).containsExactlyInAnyOrderElementsOf(secondCycle);

		InvoiceView thirdInvoice = period(plan, 2);
		InvoiceView fourthInvoice = period(plan, 3);
		step(thirdInvoice.overdueAt().minus(Duration.ofDays(1)).plusSeconds(2));
		step(thirdInvoice.overdueAt().plusSeconds(1));
		awaitStatus(thirdInvoice, InvoiceStatus.OVERDUE);
		awaitHoldDecided(thirdInvoice, InvoiceStatus.OVERDUE);
		assertThat(hold(plan)).isEqualTo(third);
		UUID october1 = visitOn(plan, fourth);
		assertThat(inEthiopia(() -> this.agreements.occurrence(october1)).heldUnpaid()).isTrue();

		Instant paidAt = LocalDate.of(2029, 9, 30).atTime(10, 0).atZone(ADDIS_ABABA).toInstant();
		assertThat(paidAt).isBefore(fourthInvoice.overdueAt());
		step(paidAt);
		pay(thirdInvoice, inEthiopia(() -> this.invoices.get(thirdInvoice.id())).balance());
		awaitHoldDecided(thirdInvoice, InvoiceStatus.PAID);
		assertThat(hold(plan)).isNull();
		assertThat(inEthiopia(() -> this.agreements.occurrence(october1))).satisfies(visit -> {
			assertThat(visit.status()).as("inside the lock window").isEqualTo(OccurrenceStatus.SKIPPED);
			assertThat(visit.heldUnpaid()).isTrue();
		});
		assertThat(heldVisitCredits(plan)).extracting(Credit::visit).doesNotContain(october1);

		pay(fourthInvoice, inEthiopia(() -> this.invoices.get(fourthInvoice.id())).balance());
		awaitStatus(fourthInvoice, InvoiceStatus.PAID);
		awaitHoldDecided(fourthInvoice, InvoiceStatus.PAID);
		List<UUID> expected = new java.util.ArrayList<>(secondCycle);
		expected.add(october1);
		assertThat(heldVisitCredits(plan)).extracting(Credit::visit).containsExactlyInAnyOrderElementsOf(expected);
	}

	// --- Helpers ---

	/**
	 * Starts billing the plan, pays its first cycle, and lets the second cycle's invoice stay unpaid
	 * past its grace period: the plan is on hold from the second cycle.
	 * @return the second cycle's invoice, overdue
	 */
	private InvoiceView heldOnTheSecondCycle(AgreementView plan) {
		inEthiopia(() -> this.billing.startBilling(plan.id(), "customer-app"));
		InvoiceView first = periodInvoices(plan).getFirst();
		pay(first, first.balance());
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.agreements.get(plan.id())).status() == AgreementStatus.ACTIVE);
		step(SECOND_CYCLE.minusDays(7).atStartOfDay(ADDIS_ABABA).toInstant().plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> periodInvoices(plan).size() == 2);
		InvoiceView second = periodInvoices(plan).getLast();
		step(second.overdueAt().minus(Duration.ofDays(1)).plusSeconds(2));
		step(second.overdueAt().plusSeconds(1));
		awaitStatus(second, InvoiceStatus.OVERDUE);
		awaitHoldDecided(second, InvoiceStatus.OVERDUE);
		assertThat(hold(plan)).isEqualTo(SECOND_CYCLE);
		assertThat(openVisitsFrom(plan, SECOND_CYCLE)).isEmpty();
		return inEthiopia(() -> this.invoices.get(second.id()));
	}

	/** A HELD_VISIT grant, as promotions stored it. */
	record Credit(UUID grantId, UUID visit, BigDecimal amount, String currency, String status, Instant expiresAt) {
	}

	/** The HELD_VISIT credit granted for the plan's visits, once promotions handled every event. */
	private List<Credit> heldVisitCredits(AgreementView plan) {
		await().atMost(TIMEOUT)
			.until(() -> this.recorder.heldVisitCreditsFor(plan.id())
				.stream()
				.allMatch(event -> this.processed.isProcessed(CREDITS_CONSUMER, event.eventId())));
		return this.jdbc.sql("""
				SELECT id, source_reference, amount, amount_currency, status, expires_at FROM service_credit_grants
				WHERE source = 'HELD_VISIT'
				  AND source_reference IN (SELECT id FROM occurrences WHERE agreement_id = :plan)
				ORDER BY id""")
			.param("plan", plan.id())
			.query((row, number) -> new Credit(row.getObject("id", UUID.class),
					row.getObject("source_reference", UUID.class), row.getBigDecimal("amount"),
					row.getString("amount_currency"), row.getString("status"),
					row.getTimestamp("expires_at").toInstant()))
			.list();
	}

	/**
	 * The hold has ended and left the overdue cycle's visits of 6, 8 and 10 August skipped and held,
	 * but the cycle was not paid: nothing is published for credit, and nothing is granted.
	 */
	private void assertNoCreditForTheMissedVisits(AgreementView plan) {
		assertThat(hold(plan)).isNull();
		for (LocalDate date : List.of(LocalDate.of(2029, 8, 6), LocalDate.of(2029, 8, 8), LocalDate.of(2029, 8, 10))) {
			UUID visit = visitOn(plan, date);
			assertThat(inEthiopia(() -> this.agreements.occurrence(visit)).heldUnpaid()).as("%s", date).isTrue();
		}
		assertThat(this.recorder.heldVisitCreditsFor(plan.id())).isEmpty();
		assertThat(heldVisitCredits(plan)).isEmpty();
	}

	/** The plan's one visit on a local date. */
	private UUID visitOn(AgreementView plan, LocalDate date) {
		return inEthiopia(() -> this.agreements.occurrences(plan.id()))
			.stream()
			.filter(visit -> visit.localStart().toLocalDate().equals(date))
			.map(OccurrenceView::id)
			.reduce((one, other) -> {
				throw new IllegalStateException("Two visits on " + date);
			})
			.orElseThrow();
	}

	private InvoiceView period(AgreementView plan, int number) {
		return periodInvoices(plan).stream()
			.filter(invoice -> invoice.periodNumber() == number)
			.findFirst()
			.orElseThrow();
	}

	/** Moves the clock on and waits until the plan's timers due by then have fired. */
	private void step(Instant to) {
		this.clock.fixAt(to);
		await().atMost(TIMEOUT).until(() -> this.jdbc.sql("""
				SELECT count(*) FROM shared_timer WHERE status = 'SCHEDULED' AND next_attempt_at <= :now
				  AND (target_id = :plan
				       OR target_id IN (SELECT id FROM billing_schedules WHERE agreement_id = :plan)
				       OR target_id IN (SELECT id FROM invoices WHERE agreement_id = :plan))
				""").param("now", java.sql.Timestamp.from(to)).param("plan", this.planId).query(Long.class).single() == 0);
	}

	private void pay(InvoiceView invoice, Money amount) {
		inEthiopia(() -> this.invoices.allocatePayment(PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), amount),
				GATEWAY, "fake-gateway"));
	}

	/**
	 * Reminder {@code number} of the invoice was published and sent to the payer by SMS, with what is
	 * owed, the currency, the plan's reference and the invoice number.
	 */
	private void assertReminded(InvoiceView invoice, int number, AgreementView plan) {
		await().atMost(TIMEOUT)
			.until(() -> this.recorder.remindersFor(invoice.id()).stream().anyMatch(event -> event.reminder() == number));
		InvoicePaymentReminderDue reminder = this.recorder.remindersFor(invoice.id())
			.stream()
			.filter(event -> event.reminder() == number)
			.findFirst()
			.orElseThrow();
		assertThat(reminder.dueAt()).isEqualTo(invoice.dueAt());
		Recipient payer = Recipient.customer(PAYER);
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.notifications.find(reminder.eventId(), PaymentReminderNotices.TYPE, payer))
				.map(notification -> notification.deliveries()
					.stream()
					.anyMatch(delivery -> delivery.channel() == NotificationChannel.SMS
							&& delivery.status() == DeliveryStatus.SENT))
				.orElse(false));
		NotificationView sent = inEthiopia(
				() -> this.notifications.find(reminder.eventId(), PaymentReminderNotices.TYPE, payer)).orElseThrow();
		UUID smsDelivery = sent.deliveries()
			.stream()
			.filter(delivery -> delivery.channel() == NotificationChannel.SMS)
			.findFirst()
			.orElseThrow()
			.id();
		OutboundMessage message = this.sms.callsTo(FakeRecipientDirectory.addressOf(payer, NotificationChannel.SMS))
			.stream()
			.filter(call -> call.idempotencyKey().equals(smsDelivery))
			.findFirst()
			.orElseThrow();
		assertThat(message.body()).contains(invoice.balance().amount().setScale(2).toPlainString(), "ETB",
				plan.reference(), invoice.number(), "https://www.example.test/pay/");
		// A signed link for this invoice only, expiring when its grace period ends (PR #128, question 4).
		assertThat(this.jdbc.sql("""
				SELECT expires_at FROM payment_links
				WHERE invoice_id = :invoice AND origin = 'PAYMENT_REMINDER' ORDER BY created_at""")
			.param("invoice", invoice.id())
			.query(java.sql.Timestamp.class)
			.list()).hasSize(number).allSatisfy(expiresAt -> assertThat(expiresAt.toInstant()).isEqualTo(invoice.overdueAt()));
	}

	private void awaitStatus(InvoiceView invoice, InvoiceStatus status) {
		await().atMost(TIMEOUT).until(() -> inEthiopia(() -> this.invoices.get(invoice.id())).status() == status);
	}

	/** The unpaid-hold listener has handled the invoice's move to {@code status}. */
	private void awaitHoldDecided(InvoiceView invoice, InvoiceStatus status) {
		await().atMost(TIMEOUT).until(() -> this.recorder.statusChangesFor(invoice.id())
			.stream()
			.filter(change -> change.to() == status)
			.anyMatch(change -> this.processed.isProcessed(UnpaidPlanHolds.CONSUMER, change.eventId())));
	}

	private LocalDate hold(AgreementView plan) {
		return inEthiopia(() -> this.agreements.get(plan.id())).unpaidHoldFrom();
	}

	private List<InvoiceView> periodInvoices(AgreementView plan) {
		return inEthiopia(() -> this.invoices.findByAgreement(plan.id()))
			.stream()
			.filter(invoice -> invoice.kind() == InvoiceKind.PERIOD)
			.toList();
	}

	private List<OccurrenceView> visitsFrom(AgreementView plan, LocalDate from) {
		return inEthiopia(() -> this.agreements.occurrences(plan.id()))
			.stream()
			.filter(visit -> !visit.localStart().toLocalDate().isBefore(from))
			.toList();
	}

	private List<OccurrenceView> openVisitsFrom(AgreementView plan, LocalDate from) {
		return visitsFrom(plan, from).stream().filter(visit -> visit.status().isOpen()).toList();
	}

	private List<OccurrenceView> visitsBefore(AgreementView plan, LocalDate before) {
		return inEthiopia(() -> this.agreements.occurrences(plan.id()))
			.stream()
			.filter(visit -> visit.localStart().toLocalDate().isBefore(before))
			.toList();
	}

	/** The payment reminders of the plan's invoices, once their deliveries are final. */
	private void deleteReminders() {
		if (this.planId == null) {
			return;
		}
		List<UUID> events = this.jdbc.sql("SELECT id FROM invoices WHERE agreement_id = :plan")
			.param("plan", this.planId)
			.query(UUID.class)
			.list()
			.stream()
			.flatMap(invoice -> this.recorder.remindersFor(invoice).stream())
			.map(InvoicePaymentReminderDue::eventId)
			.toList();
		if (events.isEmpty()) {
			return;
		}
		String ofEvents = "SELECT id FROM notifications WHERE notification_type = :type AND source_event_id IN (:events)";
		await().atMost(TIMEOUT)
			.until(() -> this.jdbc.sql("SELECT count(*) FROM notification_deliveries WHERE notification_id IN ("
					+ ofEvents + ") AND status IN ('PENDING', 'RETRYING')")
				.param("type", PaymentReminderNotices.TYPE)
				.param("events", events)
				.query(Long.class)
				.single() == 0);
		this.jdbc.sql("DELETE FROM notification_deliveries WHERE notification_id IN (" + ofEvents + ")")
			.param("type", PaymentReminderNotices.TYPE)
			.param("events", events)
			.update();
		this.jdbc.sql("DELETE FROM notifications WHERE notification_type = :type AND source_event_id IN (:events)")
			.param("type", PaymentReminderNotices.TYPE)
			.param("events", events)
			.update();
	}

}
