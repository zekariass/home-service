package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.GATEWAY;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.time.TestClock;

/**
 * Plan P0.26: "A reminder timer fires before the due date and is cancelled when the invoice is
 * paid." With the illustrative test configuration an additional invoice issued at {@link #NOW} is
 * due 72 hours later, reminded 48 and 24 hours before that, and overdue 48 hours after it.
 */
@IntegrationTest
class InvoiceTimersIntegrationTest {

	static final Instant NOW = Instant.parse("2028-10-02T07:00:00Z");

	static final Duration TIMEOUT = Duration.ofSeconds(20);

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	BillingEventRecorder recorder;

	@Autowired
	AuditLog auditLog;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	TestClock clock;

	BillingFixtures fixtures;

	AgreementView order;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new BillingFixtures(this.agreements, this.jdbc);
		this.order = this.fixtures.oneTimeOrder(LocalDate.of(2028, 10, 20), PAYER);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void issuingSchedulesTheRemindersTheDueDateAndTheEndOfTheGracePeriod() {
		InvoiceView issued = issued();
		assertThat(issued.dueAt()).isEqualTo(NOW.plus(Duration.ofHours(72)));
		assertThat(issued.overdueAt()).isEqualTo(NOW.plus(Duration.ofHours(120)));
		assertThat(timers(issued.id())).containsExactlyInAnyOrderEntriesOf(Map.of(
				InvoiceService.REMIND_ACTION + "@" + NOW.plus(Duration.ofHours(24)), "SCHEDULED",
				InvoiceService.REMIND_ACTION + "@" + NOW.plus(Duration.ofHours(48)), "SCHEDULED",
				InvoiceService.DUE_ACTION + "@" + issued.dueAt(), "SCHEDULED",
				InvoiceService.OVERDUE_ACTION + "@" + issued.overdueAt(), "SCHEDULED"));
	}

	@Test
	void aReminderFiresBeforeTheDueDateAndPayingCancelsTheRest() {
		InvoiceView issued = issued();

		this.clock.fixAt(NOW.plus(Duration.ofHours(24)).plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> !this.recorder.remindersFor(issued.id()).isEmpty());

		InvoicePaymentReminderDue reminder = this.recorder.remindersFor(issued.id()).getFirst();
		assertThat(reminder.reminder()).isEqualTo(1);
		assertThat(reminder.dueAt()).isEqualTo(issued.dueAt());
		assertThat(reminder.marketId()).isEqualTo(ETHIOPIA);
		assertThat(this.clock.instant()).isBefore(issued.dueAt());
		assertThat(status(issued.id())).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(timers(issued.id())).containsEntry(
				InvoiceService.REMIND_ACTION + "@" + NOW.plus(Duration.ofHours(48)), "SCHEDULED");

		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), issued.id(), issued.total()), GATEWAY, "fake-gateway"));

		assertThat(status(issued.id())).isEqualTo(InvoiceStatus.PAID);
		// The timers are cancelled once the payment has committed (InvoiceTimerCancellation).
		await().atMost(TIMEOUT).untilAsserted(() -> assertThat(timers(issued.id())).containsExactlyInAnyOrderEntriesOf(Map.of(
				InvoiceService.REMIND_ACTION + "@" + NOW.plus(Duration.ofHours(24)), "FIRED",
				InvoiceService.REMIND_ACTION + "@" + NOW.plus(Duration.ofHours(48)), "CANCELLED",
				InvoiceService.DUE_ACTION + "@" + issued.dueAt(), "CANCELLED",
				InvoiceService.OVERDUE_ACTION + "@" + issued.overdueAt(), "CANCELLED")));

		// Past every cancelled time: nothing more happens to the paid invoice.
		this.clock.fixAt(issued.overdueAt().plusSeconds(60));
		await().during(Duration.ofSeconds(2)).atMost(TIMEOUT).until(() -> true);
		assertThat(this.recorder.remindersFor(issued.id())).hasSize(1);
		assertThat(status(issued.id())).isEqualTo(InvoiceStatus.PAID);
	}

	/**
	 * Review S1: a payment never waits for a timer row. A running due-date handler holds its timer
	 * row (as the timer scheduler does) and then locks the invoice; if the payment cancelled the
	 * timers while holding the invoice, the two would deadlock. The timers are cancelled after the
	 * payment commits.
	 */
	@Test
	void aPaymentDoesNotWaitForARunningTimerAndItsTimersAreCancelledAfterwards() throws Exception {
		InvoiceView issued = issued();
		CountDownLatch timerLocked = new CountDownLatch(1);
		CountDownLatch releaseTimer = new CountDownLatch(1);
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<?> runningTimer = pool.submit(() -> transaction.executeWithoutResult(status -> {
				this.jdbc.sql("SELECT id FROM shared_timer WHERE target_id = :id AND action = :action FOR UPDATE")
					.param("id", issued.id())
					.param("action", InvoiceService.DUE_ACTION)
					.query(UUID.class)
					.single();
				timerLocked.countDown();
				try {
					releaseTimer.await(30, TimeUnit.SECONDS);
				}
				catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
				}
			}));
			assertThat(timerLocked.await(20, TimeUnit.SECONDS)).isTrue();

			// Completes while the timer row is held (it would wait for it if it cancelled the timers).
			pool.submit(() -> inEthiopia(() -> this.invoices.allocatePayment(
					PaymentToAllocate.toOne(UuidV7.next(), issued.id(), issued.total()), GATEWAY, "fake-gateway")))
				.get(10, TimeUnit.SECONDS);
			assertThat(status(issued.id())).isEqualTo(InvoiceStatus.PAID);

			releaseTimer.countDown();
			runningTimer.get(20, TimeUnit.SECONDS);
		}
		finally {
			releaseTimer.countDown();
			pool.shutdownNow();
		}
		await().atMost(TIMEOUT).until(() -> !timers(issued.id()).containsValue("SCHEDULED"));
	}

	@Test
	void anUnpaidInvoiceBecomesDueThenOverdueAndCanBeWrittenOff() {
		InvoiceView issued = issued();

		this.clock.fixAt(issued.dueAt().plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> status(issued.id()) == InvoiceStatus.DUE);
		// The due timer and both reminder timers are due together, and each reminder reaches the
		// recorder through an event after its own commit, so the reminders can arrive after the status.
		await().atMost(TIMEOUT)
			.untilAsserted(() -> assertThat(this.recorder.remindersFor(issued.id()))
				.extracting(InvoicePaymentReminderDue::reminder)
				.containsExactlyInAnyOrder(1, 2));
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.writeOff(issued.id(), STAFF, "admin-console", "x")))
			.isInstanceOf(TransitionRejectedException.class);

		this.clock.fixAt(issued.overdueAt().plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> status(issued.id()) == InvoiceStatus.OVERDUE);

		InvoiceView writtenOff = inEthiopia(
				() -> this.invoices.writeOff(issued.id(), STAFF, "admin-console", "uncollectable after follow-up"));
		assertThat(writtenOff.status()).isEqualTo(InvoiceStatus.WRITTEN_OFF);
		assertThat(inEthiopia(() -> this.auditLog.entriesFor(ETHIOPIA, BillingRecords.INVOICE, issued.id().toString())))
			.singleElement()
			.satisfies(entry -> assertThat(entry.action()).isEqualTo("billing.invoice.written-off"));
		assertThat(inEthiopia(() -> this.invoices.history(issued.id())))
			.extracting(entry -> entry.newStatus())
			.containsExactly("DRAFT", "ISSUED", "DUE", "OVERDUE", "WRITTEN_OFF");
	}

	@Test
	void aPartlyPaidInvoiceIsStillRemindedAndBecomesOverdue() {
		InvoiceView issued = issued();
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), issued.id(), Money.of("100.00", "ETB")), GATEWAY,
				"fake-gateway"));
		assertThat(status(issued.id())).isEqualTo(InvoiceStatus.PARTLY_PAID);

		this.clock.fixAt(NOW.plus(Duration.ofHours(24)).plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> !this.recorder.remindersFor(issued.id()).isEmpty());

		this.clock.fixAt(issued.overdueAt().plusSeconds(1));
		await().atMost(TIMEOUT).until(() -> status(issued.id()) == InvoiceStatus.OVERDUE);

		// An overdue invoice still takes the rest of its payment.
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), issued.id(), issued.total().minus(Money.of("100.00", "ETB"))),
				GATEWAY, "fake-gateway"));
		assertThat(status(issued.id())).isEqualTo(InvoiceStatus.PAID);
	}

	private InvoiceView issued() {
		InvoiceView draft = inEthiopia(() -> this.invoices.createDraft(this.order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.LATE_CANCELLATION_FEE, Money.of("300.00", "ETB"))), STAFF,
				"admin-console"));
		return inEthiopia(() -> this.invoices.issue(draft.id(), STAFF, "admin-console"));
	}

	private InvoiceStatus status(UUID invoiceId) {
		return inEthiopia(() -> this.invoices.get(invoiceId)).status();
	}

	/** The invoice's timers, as "action@due time" to status. */
	private Map<String, String> timers(UUID invoiceId) {
		return this.jdbc.sql("SELECT action, due_at, status FROM shared_timer WHERE target_id = :id")
			.param("id", invoiceId)
			.query((rs, row) -> Map.entry(
					rs.getString("action") + "@" + rs.getTimestamp("due_at").toInstant(), rs.getString("status")))
			.list()
			.stream()
			.collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

}
