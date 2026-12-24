package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.ADDIS_ABABA;
import static com.homeservice.api.billing.BillingFixtures.GATEWAY;
import static com.homeservice.api.billing.BillingFixtures.MONTHLY_FEE;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.VISIT_PRICE;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.scheduling.agreement.AgreementEvent;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.LockReason;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.shared.events.ProcessedEvents;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * Billing schedules on agreements (Plan P0.26): the first invoice when billing starts, later
 * periods by timer, and the agreement's first payment confirmed when its first invoice is paid. With
 * the illustrative configuration a plan is billed in 28-day cycles, a period is issued 7 days before
 * it starts, and an invoice is due 72 hours after it is issued or when its service starts, if that
 * is sooner.
 */
@IntegrationTest
class BillingScheduleIntegrationTest {

	/** A Monday morning. */
	static final Instant NOW = Instant.parse("2029-07-02T06:00:00Z");

	static final Duration TIMEOUT = Duration.ofSeconds(20);

	@Autowired
	AgreementService agreements;

	@Autowired
	BillingService billing;

	@Autowired
	InvoiceService invoices;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	BillingEventRecorder recorder;

	@Autowired
	AgreementActivation activation;

	@Autowired
	ProcessedEvents processed;

	@Autowired
	TestClock clock;

	BillingFixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new BillingFixtures(this.agreements, this.jdbc);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void aOneTimeOrderIsInvoicedOnceForItsVisitAndTheVisitIsLocked() {
		AgreementView order = this.fixtures.oneTimeOrder(LocalDate.of(2029, 7, 10), PAYER);

		BillingScheduleView schedule = inEthiopia(() -> this.billing.startBilling(order.id(), "customer-app"));

		assertThat(schedule.cadence()).isEqualTo(BillingCadence.SINGLE);
		assertThat(schedule.endedAt()).isEqualTo(NOW);
		InvoiceView invoice = onlyInvoice(order);
		OccurrenceView visit = inEthiopia(() -> this.agreements.occurrences(order.id())).getFirst();
		assertThat(invoice.kind()).isEqualTo(InvoiceKind.PERIOD);
		assertThat(invoice.status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(invoice.periodNumber()).isZero();
		assertThat(invoice.payerCustomerId()).isEqualTo(PAYER);
		assertThat(invoice.total()).isEqualTo(VISIT_PRICE);
		assertThat(invoice.lines()).singleElement().satisfies(line -> {
			assertThat(line.item()).isEqualTo(InvoiceItem.VISIT);
			assertThat(line.quantity()).isEqualTo(1);
			assertThat(line.occurrenceId()).isEqualTo(visit.id());
		});
		assertThat(invoice.issuedAt()).isEqualTo(NOW);
		assertThat(invoice.dueAt()).isEqualTo(NOW.plus(Duration.ofHours(72)));
		assertThat(visit.locks()).contains(LockReason.INVOICED);

		// Idempotent: starting again returns the schedule and issues nothing more.
		assertThat(inEthiopia(() -> this.billing.startBilling(order.id(), "customer-app"))).isEqualTo(schedule);
		assertThat(inEthiopia(() -> this.invoices.findByAgreement(order.id()))).hasSize(1);
	}

	@Test
	void anInvoiceIsDueBeforeTheServiceItCharges() {
		AgreementView order = this.fixtures.oneTimeOrder(LocalDate.of(2029, 7, 3), PAYER);
		inEthiopia(() -> this.billing.startBilling(order.id(), "customer-app"));
		// 09:00 in Addis Ababa the next day: sooner than the 72-hour payment terms.
		assertThat(onlyInvoice(order).dueAt())
			.isEqualTo(LocalDate.of(2029, 7, 3).atTime(LocalTime.of(9, 0)).atZone(ADDIS_ABABA).toInstant());
	}

	@Test
	void aPlanIsInvoicedPerCycleForTheVisitsOfItsScheduleAndTheNextCycleByTimer() {
		// Monday, Wednesday and Friday for 8 weeks from Monday 9 July: two 28-day cycles of 12 visits.
		AgreementView plan = this.fixtures.plan(LocalDate.of(2029, 7, 9), 8);

		BillingScheduleView schedule = inEthiopia(() -> this.billing.startBilling(plan.id(), "customer-app"));

		assertThat(schedule.cadence()).isEqualTo(BillingCadence.CYCLE);
		assertThat(schedule.cycleDays()).isEqualTo(28);
		InvoiceView first = onlyInvoice(plan);
		assertThat(first.periodStartsOn()).isEqualTo(LocalDate.of(2029, 7, 9));
		assertThat(first.periodEndsOn()).isEqualTo(LocalDate.of(2029, 8, 6));
		assertThat(first.lines()).singleElement().satisfies(line -> {
			assertThat(line.item()).isEqualTo(InvoiceItem.VISIT);
			assertThat(line.quantity()).isEqualTo(12);
			assertThat(line.unitAmount()).isEqualTo(VISIT_PRICE);
		});
		assertThat(first.total()).isEqualTo(Money.of("15000.00", "ETB"));
		// The cycle's visits generated so far are locked as invoiced (Design §15.7).
		List<OccurrenceView> generated = inEthiopia(() -> this.agreements.occurrences(plan.id()));
		assertThat(generated).isNotEmpty()
			.allSatisfy(visit -> assertThat(visit.locks()).as(visit.startsAt().toString()).contains(LockReason.INVOICED));

		// The second cycle starts on 6 August: issued 7 days before, at midnight in Addis Ababa.
		Instant secondIssue = LocalDate.of(2029, 7, 30).atStartOfDay(ADDIS_ABABA).toInstant();
		assertThat(schedule.nextPeriod()).isEqualTo(1);
		assertThat(schedule.nextIssueAt()).isEqualTo(secondIssue);
		assertThat(this.jdbc.sql("SELECT status FROM shared_timer WHERE idempotency_key = :key")
			.param("key", BillingService.ISSUE_PERIOD_ACTION + ":" + schedule.id() + ":1")
			.query(String.class)
			.single()).isEqualTo("SCHEDULED");

		// Later cycles are issued once the agreement is confirmed.
		pay(first);
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.agreements.get(plan.id())).status() == AgreementStatus.ACTIVE);

		this.clock.fixAt(secondIssue.plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> inEthiopia(() -> this.invoices.findByAgreement(plan.id())).size() == 2);

		InvoiceView second = inEthiopia(() -> this.invoices.findByAgreement(plan.id())).getLast();
		assertThat(second.periodNumber()).isEqualTo(1);
		assertThat(second.periodStartsOn()).isEqualTo(LocalDate.of(2029, 8, 6));
		assertThat(second.lines().getFirst().quantity()).isEqualTo(12);
		assertThat(second.number()).isNotEqualTo(first.number());
		// The plan has no third cycle: the schedule ends.
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.billing.findSchedule(plan.id())).orElseThrow().endedAt() != null);
	}

	/** Review S4: a plan whose first invoice is unpaid is not invoiced further; paying it catches up. */
	@Test
	void aPlansNextCycleWaitsForItsFirstPayment() {
		AgreementView plan = this.fixtures.plan(LocalDate.of(2029, 7, 9), 8);
		BillingScheduleView schedule = inEthiopia(() -> this.billing.startBilling(plan.id(), "customer-app"));
		InvoiceView first = onlyInvoice(plan);

		this.clock.fixAt(schedule.nextIssueAt().plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> "FIRED".equals(timerStatus(schedule, 1)));
		assertThat(inEthiopia(() -> this.invoices.findByAgreement(plan.id()))).hasSize(1);
		assertThat(inEthiopia(() -> this.billing.findSchedule(plan.id())).orElseThrow().nextPeriod()).isEqualTo(1);

		pay(first);

		await().atMost(TIMEOUT).until(() -> inEthiopia(() -> this.invoices.findByAgreement(plan.id())).size() == 2);
		// Billing confirms the agreement and then catches up once (BillingCatchUp): nothing twice.
		await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).until(() -> true);
		assertThat(inEthiopia(() -> this.invoices.findByAgreement(plan.id()))).extracting(InvoiceView::periodNumber)
			.containsExactly(0, 1);
	}

	/**
	 * Re-review R1: an agreement confirmed by staff through the scheduling module, not by paying its
	 * first invoice, is billed on: the period whose timer fired meanwhile, and the next one's timer.
	 */
	@Test
	void aPlanConfirmedByStaffIsBilledOn() {
		// Monday, Wednesday and Friday for 12 weeks from Monday 9 July: three 28-day cycles.
		AgreementView plan = this.fixtures.plan(LocalDate.of(2029, 7, 9), 12);
		BillingScheduleView schedule = inEthiopia(() -> this.billing.startBilling(plan.id(), "customer-app"));
		this.clock.fixAt(schedule.nextIssueAt().plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> "FIRED".equals(timerStatus(schedule, 1)));
		assertThat(inEthiopia(() -> this.invoices.findByAgreement(plan.id()))).hasSize(1);

		inEthiopia(() -> this.agreements.transition(plan.id(), AgreementEvent.CONFIRM_PAYMENT,
				Actor.staff("staff-test-finance"), "admin-console", "bank transfer seen"));

		await().atMost(TIMEOUT).until(() -> inEthiopia(() -> this.invoices.findByAgreement(plan.id())).size() == 2);
		InvoiceView second = inEthiopia(() -> this.invoices.findByAgreement(plan.id())).getLast();
		assertThat(second.periodNumber()).isEqualTo(1);
		assertThat(second.periodStartsOn()).isEqualTo(LocalDate.of(2029, 8, 6));
		assertThat(second.lines().getFirst().quantity()).isEqualTo(12);
		// The third cycle starts on 3 September: its timer is set for 7 days before.
		Instant thirdIssue = LocalDate.of(2029, 8, 27).atStartOfDay(ADDIS_ABABA).toInstant();
		BillingScheduleView after = inEthiopia(() -> this.billing.findSchedule(plan.id())).orElseThrow();
		assertThat(after.nextPeriod()).isEqualTo(2);
		assertThat(after.nextIssueAt()).isEqualTo(thirdIssue);
		assertThat(after.endedAt()).isNull();
		assertThat(timerStatus(schedule, 2)).isEqualTo("SCHEDULED");

		// Catching up again issues nothing more and finds the same timer.
		inEthiopia(() -> this.billing.catchUpAfterConfirmation(plan.id()));
		assertThat(inEthiopia(() -> this.invoices.findByAgreement(plan.id()))).hasSize(2);
		assertThat(this.jdbc.sql("SELECT count(*) FROM shared_timer WHERE target_id = :id")
			.param("id", schedule.id())
			.query(Long.class)
			.single()).isEqualTo(2);
	}

	/**
	 * Re-review R2, open question 15 (placeholder): a first invoice paid weeks late bills the current
	 * cycle and the later ones, never a cycle that ended while the agreement waited. The current
	 * cycle has started, so its invoice is due when issued.
	 */
	@Test
	void aLateFirstPaymentBillsFromTheCurrentPeriodOnly() {
		AgreementView plan = this.fixtures.plan(LocalDate.of(2029, 7, 9), 12);
		BillingScheduleView schedule = inEthiopia(() -> this.billing.startBilling(plan.id(), "customer-app"));
		InvoiceView first = onlyInvoice(plan);

		// Monday 10 September, in the third cycle (3 September to 1 October).
		Instant paidAt = LocalDate.of(2029, 9, 10).atTime(LocalTime.of(10, 0)).atZone(ADDIS_ABABA).toInstant();
		this.clock.fixAt(paidAt);
		await().atMost(TIMEOUT).until(() -> "FIRED".equals(timerStatus(schedule, 1)));
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.invoices.get(first.id())).status() == InvoiceStatus.OVERDUE);
		assertThat(inEthiopia(() -> this.invoices.findByAgreement(plan.id()))).hasSize(1);

		pay(first);

		await().atMost(TIMEOUT).until(() -> inEthiopia(() -> this.invoices.findByAgreement(plan.id())).size() == 2);
		await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).until(() -> true);
		List<InvoiceView> all = inEthiopia(() -> this.invoices.findByAgreement(plan.id()));
		assertThat(all).extracting(InvoiceView::periodNumber).containsExactly(0, 2);
		InvoiceView current = all.getLast();
		assertThat(current.periodStartsOn()).isEqualTo(LocalDate.of(2029, 9, 3));
		assertThat(current.lines().getFirst().quantity()).isEqualTo(12);
		assertThat(current.issuedAt()).isEqualTo(paidAt);
		assertThat(current.dueAt()).isEqualTo(paidAt);
		// The plan has no fourth cycle: the schedule ends.
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.billing.findSchedule(plan.id())).orElseThrow().endedAt() != null);
	}

	@Test
	void aPlacementIsInvoicedItsMonthlyFeePerMonth() {
		AgreementView placement = this.fixtures.placement(LocalDate.of(2029, 7, 9));

		BillingScheduleView schedule = inEthiopia(() -> this.billing.startBilling(placement.id(), "customer-app"));

		assertThat(schedule.cadence()).isEqualTo(BillingCadence.MONTH);
		InvoiceView first = onlyInvoice(placement);
		assertThat(first.periodStartsOn()).isEqualTo(LocalDate.of(2029, 7, 9));
		assertThat(first.periodEndsOn()).isEqualTo(LocalDate.of(2029, 8, 9));
		assertThat(first.lines()).singleElement().satisfies(line -> {
			assertThat(line.item()).isEqualTo(InvoiceItem.MONTHLY_FEE);
			assertThat(line.quantity()).isEqualTo(1);
		});
		assertThat(first.total()).isEqualTo(MONTHLY_FEE);
		assertThat(schedule.nextIssueAt()).isEqualTo(LocalDate.of(2029, 8, 2).atStartOfDay(ADDIS_ABABA).toInstant());
		assertThat(schedule.endedAt()).isNull();
	}

	@Test
	void payingTheFirstInvoiceConfirmsTheAgreement() {
		AgreementView order = this.fixtures.oneTimeOrder(LocalDate.of(2029, 7, 10), PAYER);
		inEthiopia(() -> this.billing.startBilling(order.id(), "customer-app"));
		assertThat(order.status()).isEqualTo(AgreementStatus.AWAITING_PAYMENT);

		InvoiceView invoice = onlyInvoice(order);
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), invoice.total()), GATEWAY, "fake-gateway"));

		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.agreements.get(order.id())).status() == AgreementStatus.ACTIVE);
	}

	/** Review N5: the first payment's event delivered again confirms nothing more. */
	@Test
	void aRedeliveredFirstPaymentIsProcessedOnce() {
		AgreementView order = this.fixtures.oneTimeOrder(LocalDate.of(2029, 7, 10), PAYER);
		inEthiopia(() -> this.billing.startBilling(order.id(), "customer-app"));
		InvoiceView invoice = onlyInvoice(order);
		pay(invoice);
		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.agreements.get(order.id())).status() == AgreementStatus.ACTIVE);
		InvoiceStatusChanged paid = this.recorder.statusChangesFor(invoice.id())
			.stream()
			.filter(change -> change.to() == InvoiceStatus.PAID)
			.findFirst()
			.orElseThrow();
		assertThat(this.processed.isProcessed(AgreementActivation.CONSUMER, paid.eventId())).isTrue();

		inEthiopia(() -> this.activation.on(paid));

		await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).until(() -> true);
		List<StatusHistoryEntry> history = inEthiopia(() -> this.agreements.history(order.id()));
		assertThat(history).filteredOn(entry -> entry.event().equals(AgreementEvent.CONFIRM_PAYMENT.name())).hasSize(1);
	}

	@Test
	void payingAPlacementsFirstInvoiceStartsItsTrial() {
		AgreementView placement = this.fixtures.placement(LocalDate.of(2029, 7, 9));
		inEthiopia(() -> this.billing.startBilling(placement.id(), "customer-app"));

		InvoiceView invoice = onlyInvoice(placement);
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), invoice.total()), GATEWAY, "fake-gateway"));

		await().atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.agreements.get(placement.id())).status() == AgreementStatus.TRIAL);
	}

	@Test
	void aPartPaymentDoesNotConfirmTheAgreement() {
		AgreementView order = this.fixtures.oneTimeOrder(LocalDate.of(2029, 7, 10), PAYER);
		inEthiopia(() -> this.billing.startBilling(order.id(), "customer-app"));

		InvoiceView invoice = onlyInvoice(order);
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("100.00", "ETB")), GATEWAY,
				"fake-gateway"));

		await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).until(() -> true);
		assertThat(inEthiopia(() -> this.agreements.get(order.id())).status()).isEqualTo(AgreementStatus.AWAITING_PAYMENT);
	}

	@Test
	void anEndedAgreementIsNotBilled() {
		AgreementView order = this.fixtures.oneTimeOrder(LocalDate.of(2029, 7, 10), PAYER);
		inEthiopia(() -> this.agreements.transition(order.id(), AgreementEvent.CANCEL, Actor.staff("staff-test"),
				"admin-console", "test"));

		assertThatThrownBy(() -> inEthiopia(() -> this.billing.startBilling(order.id(), "customer-app")))
			.isInstanceOfSatisfying(BillingRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(BillingRefusedException.Reason.AGREEMENT_ENDED));
		assertThat(inEthiopia(() -> this.billing.findSchedule(order.id()))).isEmpty();
	}

	private void pay(InvoiceView invoice) {
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), invoice.total()), GATEWAY, "fake-gateway"));
	}

	private String timerStatus(BillingScheduleView schedule, int period) {
		return this.jdbc.sql("SELECT status FROM shared_timer WHERE idempotency_key = :key")
			.param("key", BillingService.ISSUE_PERIOD_ACTION + ":" + schedule.id() + ":" + period)
			.query(String.class)
			.optional()
			.orElse("NONE");
	}

	private InvoiceView onlyInvoice(AgreementView agreement) {
		List<InvoiceView> found = inEthiopia(() -> this.invoices.findByAgreement(agreement.id()));
		assertThat(found).hasSize(1);
		return found.getFirst();
	}

}
