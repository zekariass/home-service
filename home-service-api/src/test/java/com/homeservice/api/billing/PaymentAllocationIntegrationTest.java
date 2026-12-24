package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.CUSTOMER;
import static com.homeservice.api.billing.BillingFixtures.GATEWAY;
import static com.homeservice.api.billing.BillingFixtures.OTHER_PAYER;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/** Allocation of one payment across several invoices (Plan P0.26, Design §10.11). */
@IntegrationTest
class PaymentAllocationIntegrationTest {

	static final Instant NOW = Instant.parse("2028-12-04T07:00:00Z");

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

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
		this.order = this.fixtures.oneTimeOrder(LocalDate.of(2028, 12, 20), PAYER);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void onePaymentPaysOneInvoiceInFullAndAnotherInPart() {
		InvoiceView first = issued(this.order, "500.00");
		InvoiceView second = issued(this.order, "800.00");
		UUID paymentId = UuidV7.next();

		List<PaymentAllocationView> allocated = inEthiopia(() -> this.invoices.allocatePayment(
				new PaymentToAllocate(paymentId, Money.of("800.00", "ETB"),
						List.of(new PaymentToAllocate.Share(first.id(), Money.of("500.00", "ETB")),
								new PaymentToAllocate.Share(second.id(), Money.of("300.00", "ETB")))),
				GATEWAY, "fake-gateway"));

		assertThat(allocated).hasSize(2).allSatisfy(allocation -> assertThat(allocation.paymentId()).isEqualTo(paymentId));
		InvoiceView paid = get(first.id());
		InvoiceView partly = get(second.id());
		assertThat(paid.status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(paid.balance().isZero()).isTrue();
		assertThat(partly.status()).isEqualTo(InvoiceStatus.PARTLY_PAID);
		assertThat(partly.paid()).isEqualTo(Money.of("300.00", "ETB"));
		assertThat(partly.balance()).isEqualTo(Money.of("500.00", "ETB"));
		assertThat(inEthiopia(() -> this.invoices.allocations(second.id()))).singleElement()
			.satisfies(allocation -> assertThat(allocation.amount()).isEqualTo(Money.of("300.00", "ETB")));
	}

	@Test
	void allocatingThePaymentAgainIsIdempotentAndDifferentSharesAreRefused() {
		InvoiceView invoice = issued(this.order, "500.00");
		PaymentToAllocate payment = PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("200.00", "ETB"));
		List<PaymentAllocationView> first = inEthiopia(() -> this.invoices.allocatePayment(payment, GATEWAY, "fake-gateway"));

		assertThat(inEthiopia(() -> this.invoices.allocatePayment(payment, GATEWAY, "fake-gateway"))).isEqualTo(first);
		assertThat(get(invoice.id()).paid()).isEqualTo(Money.of("200.00", "ETB"));
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(payment.paymentId(), invoice.id(), Money.of("250.00", "ETB")), GATEWAY,
				"fake-gateway")))
			.isInstanceOfSatisfying(BillingRefusedException.class, refused -> assertThat(refused.reason())
				.isEqualTo(BillingRefusedException.Reason.PAYMENT_ALREADY_ALLOCATED));
	}

	@Test
	void aShareIsNeverMoreThanTheInvoiceStillOwes() {
		InvoiceView invoice = issued(this.order, "500.00");
		assertRefused(PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("500.01", "ETB")),
				BillingRefusedException.Reason.SHARE_EXCEEDS_BALANCE);
		assertThat(get(invoice.id()).paid().isZero()).isTrue();
	}

	@Test
	void aPaymentIsForTheInvoicesOfOnePayer() {
		InvoiceView mine = issued(this.order, "500.00");
		InvoiceView theirs = issued(this.fixtures.oneTimeOrder(LocalDate.of(2028, 12, 21), OTHER_PAYER), "500.00");
		assertRefused(new PaymentToAllocate(UuidV7.next(), Money.of("1000.00", "ETB"),
				List.of(new PaymentToAllocate.Share(mine.id(), Money.of("500.00", "ETB")),
						new PaymentToAllocate.Share(theirs.id(), Money.of("500.00", "ETB")))),
				BillingRefusedException.Reason.DIFFERENT_PAYERS);
		// All or nothing: the first share was not kept.
		assertThat(get(mine.id()).paid().isZero()).isTrue();
	}

	@Test
	void draftsAndPaidInvoicesTakeNoPaymentAndCustomersAllocateNone() {
		InvoiceView draft = inEthiopia(() -> this.invoices.createDraft(this.order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of("100.00", "ETB"))), STAFF, "admin-console"));
		assertRefused(PaymentToAllocate.toOne(UuidV7.next(), draft.id(), Money.of("100.00", "ETB")),
				BillingRefusedException.Reason.PAYMENT_NOT_ACCEPTED);

		InvoiceView invoice = issued(this.order, "100.00");
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("100.00", "ETB")), GATEWAY,
				"fake-gateway"));
		assertRefused(PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("1.00", "ETB")),
				BillingRefusedException.Reason.PAYMENT_NOT_ACCEPTED);

		InvoiceView another = issued(this.order, "100.00");
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), another.id(), Money.of("1.00", "ETB")), CUSTOMER, "customer-app")))
			.isInstanceOfSatisfying(BillingRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(BillingRefusedException.Reason.ACTOR_NOT_ALLOWED));
	}

	@Test
	void staffDoNotRecordPaymentsUntilAManualPaymentFlowExists() {
		InvoiceView invoice = issued(this.order, "500.00");
		UUID paymentId = UuidV7.next();

		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(paymentId, invoice.id(), Money.of("500.00", "ETB")), STAFF, "admin-console")))
			.isInstanceOfSatisfying(BillingRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(BillingRefusedException.Reason.ACTOR_NOT_ALLOWED));
		assertThat(get(invoice.id()).status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(receipts(paymentId)).isZero();
	}

	/**
	 * Review M1: the same payment allocated by two transactions at once, to different invoices. The
	 * second waits for the first's receipt, then finds it and is refused: one payment pays once.
	 */
	@Test
	void onePaymentIsAllocatedOnceEvenByConcurrentTransactions() throws Exception {
		InvoiceView first = issued(this.order, "100.00");
		InvoiceView second = issued(this.order, "100.00");
		UUID paymentId = UuidV7.next();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<List<PaymentAllocationView>> racing = raceWithAHeldAllocation(pool,
					PaymentToAllocate.toOne(paymentId, first.id(), Money.of("100.00", "ETB")),
					PaymentToAllocate.toOne(paymentId, second.id(), Money.of("100.00", "ETB")), true);
			assertThatThrownBy(() -> racing.get(20, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
				.cause()
				.isInstanceOfSatisfying(BillingRefusedException.class, refused -> assertThat(refused.reason())
					.isEqualTo(BillingRefusedException.Reason.PAYMENT_ALREADY_ALLOCATED));
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(get(first.id()).status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(get(second.id()).status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(get(second.id()).paid().isZero()).isTrue();
		assertThat(allocations(paymentId)).isEqualTo(1);
		assertThat(receipts(paymentId)).isEqualTo(1);
	}

	/** Re-review N-b: when the first transaction rolls back, the waiting one allocates the payment. */
	@Test
	void aPaymentWaitingOnARolledBackAllocationIsAllocated() throws Exception {
		InvoiceView first = issued(this.order, "100.00");
		InvoiceView second = issued(this.order, "100.00");
		UUID paymentId = UuidV7.next();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<List<PaymentAllocationView>> racing = raceWithAHeldAllocation(pool,
					PaymentToAllocate.toOne(paymentId, first.id(), Money.of("100.00", "ETB")),
					PaymentToAllocate.toOne(paymentId, second.id(), Money.of("100.00", "ETB")), false);
			assertThat(racing.get(20, TimeUnit.SECONDS)).singleElement()
				.satisfies(allocation -> assertThat(allocation.invoiceId()).isEqualTo(second.id()));
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(get(first.id()).status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(get(first.id()).paid().isZero()).isTrue();
		assertThat(get(second.id()).status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(allocations(paymentId)).isEqualTo(1);
		assertThat(receipts(paymentId)).isEqualTo(1);
	}

	/**
	 * Re-review N-b: the same payment sent twice at once, its amounts written with another scale, is
	 * one allocation, and the repeat returns it.
	 */
	@Test
	void anExactConcurrentRepeatReturnsTheFirstAllocation() throws Exception {
		InvoiceView invoice = issued(this.order, "100.00");
		UUID paymentId = UuidV7.next();
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Future<List<PaymentAllocationView>> racing = raceWithAHeldAllocation(pool,
					PaymentToAllocate.toOne(paymentId, invoice.id(), Money.of("100.0000", "ETB")),
					PaymentToAllocate.toOne(paymentId, invoice.id(), Money.of("100.00", "ETB")), true);
			assertThat(racing.get(20, TimeUnit.SECONDS)).singleElement().satisfies(allocation -> {
				assertThat(allocation.invoiceId()).isEqualTo(invoice.id());
				assertThat(allocation.amount()).isEqualTo(Money.of("100.00", "ETB"));
			});
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(get(invoice.id()).status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(get(invoice.id()).paid()).isEqualTo(Money.of("100.00", "ETB"));
		assertThat(allocations(paymentId)).isEqualTo(1);
		assertThat(receipts(paymentId)).isEqualTo(1);
	}

	/**
	 * Allocates {@code held} in a transaction kept open, then {@code racing} from another thread,
	 * which must wait on the held transaction's receipt; then commits or rolls back the held one.
	 * @return the racing allocation, finishing once the held transaction has ended
	 */
	private Future<List<PaymentAllocationView>> raceWithAHeldAllocation(ExecutorService pool, PaymentToAllocate held,
			PaymentToAllocate racing, boolean commitHeld) throws Exception {
		CountDownLatch heldAllocated = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
		try {
			Future<?> holding = pool.submit(() -> inEthiopia(() -> transaction.executeWithoutResult(status -> {
				this.invoices.allocatePayment(held, GATEWAY, "fake-gateway");
				heldAllocated.countDown();
				awaitLatch(release);
				if (!commitHeld) {
					status.setRollbackOnly();
				}
			})));
			assertThat(heldAllocated.await(20, TimeUnit.SECONDS)).isTrue();

			Future<List<PaymentAllocationView>> second = pool
				.submit(() -> inEthiopia(() -> this.invoices.allocatePayment(racing, GATEWAY, "fake-gateway")));
			// It waits on the held transaction's receipt.
			assertThatThrownBy(() -> second.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);

			release.countDown();
			holding.get(20, TimeUnit.SECONDS);
			return second;
		}
		finally {
			release.countDown();
		}
	}

	private long allocations(UUID paymentId) {
		return this.jdbc.sql("SELECT count(*) FROM payment_allocations WHERE payment_id = :id")
			.param("id", paymentId)
			.query(Long.class)
			.single();
	}

	@Test
	void aRepeatWithAnotherAmountIsRefused() {
		InvoiceView invoice = issued(this.order, "500.00");
		InvoiceView other = issued(this.order, "500.00");
		UUID paymentId = UuidV7.next();
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(paymentId, invoice.id(), Money.of("200.00", "ETB")), GATEWAY, "fake-gateway"));

		assertRefused(new PaymentToAllocate(paymentId, Money.of("300.00", "ETB"),
				List.of(new PaymentToAllocate.Share(invoice.id(), Money.of("200.00", "ETB")),
						new PaymentToAllocate.Share(other.id(), Money.of("100.00", "ETB")))),
				BillingRefusedException.Reason.PAYMENT_ALREADY_ALLOCATED);
		assertThat(get(other.id()).paid().isZero()).isTrue();
	}

	@Test
	void sharesMustAddUpToTheWholePayment() {
		InvoiceView invoice = issued(this.order, "500.00");
		assertThatThrownBy(() -> new PaymentToAllocate(UuidV7.next(), Money.of("600.00", "ETB"),
				List.of(new PaymentToAllocate.Share(invoice.id(), Money.of("500.00", "ETB")))))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void anUnknownInvoiceIsNotFound() {
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), UuidV7.next(), Money.of("1.00", "ETB")), GATEWAY, "fake-gateway")))
			.isInstanceOf(InvoiceNotFoundException.class);
	}

	private void assertRefused(PaymentToAllocate payment, BillingRefusedException.Reason reason) {
		assertThatThrownBy(() -> inEthiopia(() -> this.invoices.allocatePayment(payment, GATEWAY, "fake-gateway")))
			.isInstanceOfSatisfying(BillingRefusedException.class,
					refused -> assertThat(refused.reason()).isEqualTo(reason));
	}

	private long receipts(UUID paymentId) {
		return this.jdbc.sql("SELECT count(*) FROM payment_receipts WHERE payment_id = :id")
			.param("id", paymentId)
			.query(Long.class)
			.single();
	}

	private static void awaitLatch(CountDownLatch latch) {
		try {
			if (!latch.await(Duration.ofSeconds(30).toSeconds(), TimeUnit.SECONDS)) {
				throw new IllegalStateException("Timed out waiting");
			}
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(interrupted);
		}
	}

	private InvoiceView issued(AgreementView agreement, String amount) {
		InvoiceView draft = inEthiopia(() -> this.invoices.createDraft(agreement.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of(amount, "ETB"))), STAFF, "admin-console"));
		return inEthiopia(() -> this.invoices.issue(draft.id(), STAFF, "admin-console"));
	}

	private InvoiceView get(UUID invoiceId) {
		return inEthiopia(() -> this.invoices.get(invoiceId));
	}

}
