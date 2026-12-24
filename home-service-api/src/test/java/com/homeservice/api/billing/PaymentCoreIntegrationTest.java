package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.CUSTOMER;
import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.OTHER_PAYER;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.BillingFixtures.inUganda;
import static com.homeservice.api.billing.PaymentFixtures.CARD;
import static com.homeservice.api.billing.PaymentFixtures.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.payment.gateway.GatewayException;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentLookup;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentStatus;
import com.homeservice.api.billing.payment.gateway.GatewayVerification;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * The payment core (Plan P0.28, Design §10.1, §10.5): intents fix what is paid, attempts are
 * idempotent per key and never charge twice, and only a server-side confirmation marks a payment
 * successful, after which it is allocated to its invoices and posted to the ledger once.
 */
@IntegrationTest
class PaymentCoreIntegrationTest {

	static final Instant NOW = Instant.parse("2029-02-05T07:00:00Z");

	static final Actor OTHER_CUSTOMER = Actor.customer(OTHER_PAYER.toString());

	@LocalServerPort
	int port;

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	PaymentService payments;

	@Autowired
	FakePaymentGateway fake;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	TestClock clock;

	@Autowired
	PaymentEventRecorder events;

	BillingFixtures billing;

	PaymentFixtures fixtures;

	AgreementView order;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.billing = new BillingFixtures(this.agreements, this.jdbc);
		this.fixtures = new PaymentFixtures(this.invoices, this.payments, this.fake, this.jdbc, this.port);
		this.order = this.billing.oneTimeOrder(LocalDate.of(2029, 2, 20), PAYER);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.billing.deleteCreated();
		this.clock.useSystemTime();
	}

	// --- Intents ---

	@Test
	void anIntentFixesWhatItsInvoicesStillOweAndExpiresByATimer() {
		InvoiceView first = this.fixtures.issuedInvoice(this.order, "500.00");
		InvoiceView second = this.fixtures.issuedInvoice(this.order, "800.00");

		PaymentIntentView intent = this.fixtures.intent(first.id(), second.id());

		assertThat(intent.status()).isEqualTo(PaymentIntentStatus.OPEN);
		assertThat(intent.amount()).isEqualTo(Money.of("1300.00", "ETB"));
		assertThat(intent.payerCustomerId()).isEqualTo(PAYER);
		assertThat(intent.invoices()).extracting(PaymentIntentView.InvoiceShare::amount)
			.containsExactlyInAnyOrder(Money.of("500.00", "ETB"), Money.of("800.00", "ETB"));
		// The illustrative test configuration: intents live 24 hours.
		assertThat(intent.expiresAt()).isEqualTo(NOW.plusSeconds(24 * 3600));
		assertThat(this.jdbc.sql("SELECT due_at FROM shared_timer WHERE target_id = :id AND action = :action "
				+ "AND status = 'SCHEDULED'")
			.param("id", intent.id())
			.param("action", PaymentService.EXPIRE_ACTION)
			.query(Instant.class)
			.single()).isEqualTo(intent.expiresAt());
		assertThat(inEthiopia(() -> this.payments.history(intent.id()))).singleElement()
			.satisfies(entry -> assertThat(entry.newStatus()).isEqualTo("OPEN"));
	}

	@Test
	void anIntentIsOnlyForPayableInvoicesOfOnePayerAndTheirPayer() {
		InvoiceView draft = inEthiopia(() -> this.invoices.createDraft(this.order.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of("100.00", "ETB"))), STAFF, "test"));
		assertRefused(() -> this.payments.createIntent(List.of(draft.id()), STAFF, "test"),
				PaymentRefusedException.Reason.INVOICE_NOT_PAYABLE);

		InvoiceView mine = this.fixtures.issuedInvoice(this.order, "100.00");
		InvoiceView theirs = this.fixtures
			.issuedInvoice(this.billing.oneTimeOrder(LocalDate.of(2029, 2, 21), OTHER_PAYER), "100.00");
		assertRefused(() -> this.payments.createIntent(List.of(mine.id(), theirs.id()), STAFF, "test"),
				PaymentRefusedException.Reason.INVOICES_DIFFER);
		assertRefused(() -> this.payments.createIntent(List.of(theirs.id()), CUSTOMER, "customer-app"),
				PaymentRefusedException.Reason.ACTOR_NOT_ALLOWED);
		assertRefused(() -> this.payments.createIntent(List.of(), STAFF, "test"),
				PaymentRefusedException.Reason.NO_INVOICES);
		assertThatThrownBy(() -> inEthiopia(() -> this.payments.createIntent(List.of(UuidV7.next()), STAFF, "test")))
			.isInstanceOf(InvoiceNotFoundException.class);

		// The payer may pay their own invoice.
		PaymentIntentView own = inEthiopia(() -> this.payments.createIntent(List.of(mine.id()), CUSTOMER, "customer-app"));
		this.fixtures.track(own.id());
		assertThat(own.status()).isEqualTo(PaymentIntentStatus.OPEN);
	}

	@Test
	void anInvoiceHasAtMostOneOpenIntent() {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		InvoiceView other = this.fixtures.issuedInvoice(this.order, "300.00");
		PaymentIntentView first = this.fixtures.intent(invoice.id());

		assertRefused(() -> this.payments.createIntent(List.of(invoice.id()), STAFF, "test"),
				PaymentRefusedException.Reason.INVOICE_HAS_OPEN_INTENT);
		assertRefused(() -> this.payments.createIntent(List.of(other.id(), invoice.id()), STAFF, "test"),
				PaymentRefusedException.Reason.INVOICE_HAS_OPEN_INTENT);
		assertThat(inEthiopia(() -> this.payments.openIntentFor(invoice.id()))).map(PaymentIntentView::id)
			.contains(first.id());
		assertThat(inEthiopia(() -> this.payments.openIntentFor(other.id()))).isEmpty();
		// The refused request left nothing behind: the other invoice can still get an intent.
		this.fixtures.intent(other.id());
	}

	@Test
	void anOpenIntentPastItsExpiryIsReplacedByANewOne() {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView first = this.fixtures.intent(invoice.id());
		this.clock.advance(Duration.ofHours(25));

		PaymentIntentView second = this.fixtures.intent(invoice.id());

		assertThat(second.status()).isEqualTo(PaymentIntentStatus.OPEN);
		assertThat(this.fixtures.intentNow(first.id()).status()).isEqualTo(PaymentIntentStatus.EXPIRED);
		assertThat(inEthiopia(() -> this.payments.openIntentFor(invoice.id()))).map(PaymentIntentView::id)
			.contains(second.id());
	}

	@Test
	void concurrentRequestsForOneInvoiceRaiseOneOpenIntent() throws Exception {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		int threads = 4;
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		try {
			List<Future<UUID>> results = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				results.add(executor.submit(() -> {
					start.await();
					try {
						UUID id = inEthiopia(() -> this.payments.createIntent(List.of(invoice.id()), STAFF, "test")).id();
						synchronized (this.fixtures) {
							this.fixtures.track(id);
						}
						return id;
					}
					catch (PaymentRefusedException refused) {
						assertThat(refused.reason()).isEqualTo(PaymentRefusedException.Reason.INVOICE_HAS_OPEN_INTENT);
						return null;
					}
				}));
			}
			start.countDown();
			List<UUID> created = new ArrayList<>();
			for (Future<UUID> result : results) {
				UUID id = result.get(30, TimeUnit.SECONDS);
				if (id != null) {
					created.add(id);
				}
			}
			assertThat(created).hasSize(1);
			assertThat(this.jdbc.sql("SELECT count(*) FROM payment_intent_invoices WHERE invoice_id = :invoice "
					+ "AND market_id = :market")
				.param("invoice", invoice.id())
				.param("market", ETHIOPIA)
				.query(Long.class)
				.single()).isEqualTo(1);
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	void concurrentReplacementsOfAnExpiredIntentRaiseOneAndRefuseTheOthersAsOpen() throws Exception {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView expired = this.fixtures.intent(invoice.id());
		this.clock.advance(Duration.ofHours(25));
		int threads = 4;
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		try {
			List<Future<UUID>> results = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				results.add(executor.submit(() -> {
					start.await();
					try {
						UUID id = inEthiopia(() -> this.payments.createIntent(List.of(invoice.id()), STAFF, "test")).id();
						synchronized (this.fixtures) {
							this.fixtures.track(id);
						}
						return id;
					}
					catch (PaymentRefusedException refused) {
						// Not a generic concurrency error: the loser is told to pay the open intent.
						assertThat(refused.reason()).isEqualTo(PaymentRefusedException.Reason.INVOICE_HAS_OPEN_INTENT);
						return null;
					}
				}));
			}
			start.countDown();
			List<UUID> created = new ArrayList<>();
			for (Future<UUID> result : results) {
				UUID id = result.get(30, TimeUnit.SECONDS);
				if (id != null) {
					created.add(id);
				}
			}
			assertThat(created).hasSize(1);
			assertThat(this.fixtures.intentNow(expired.id()).status()).isEqualTo(PaymentIntentStatus.EXPIRED);
			assertThat(inEthiopia(() -> this.payments.openIntentFor(invoice.id()))).map(PaymentIntentView::id)
				.contains(created.getFirst());
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	void nothingMoreIsChargedForAnInvoiceWhileItsCapturedPaymentWaitsForAllocation() throws Exception {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView paid = this.fixtures.intent(invoice.id());
		PaymentAttemptView attempt = this.fixtures.start(paid.id(), WALLET, "captured");
		this.fake.complete(attempt.id());

		try (InvoiceLock held = InvoiceLock.hold(this.transactionManager, this.jdbc, invoice.id())) {
			// The payment is captured and the intent PAID; its allocation waits for the invoice.
			inEthiopia(() -> this.payments.verify(attempt.id()));
			assertThat(this.fixtures.intentNow(paid.id()).status()).isEqualTo(PaymentIntentStatus.PAID);
			assertThat(this.fixtures.invoiceNow(invoice.id()).status()).isEqualTo(InvoiceStatus.ISSUED);

			assertRefused(() -> this.payments.createIntent(List.of(invoice.id()), STAFF, "test"),
					PaymentRefusedException.Reason.PAYMENT_BEING_ALLOCATED);
		}
		this.fixtures.awaitQuiet();

		assertThat(this.fixtures.intentNow(paid.id()).status()).isEqualTo(PaymentIntentStatus.ALLOCATED);
		// Allocated: the invoice owes nothing, so still nothing more can be charged for it.
		assertRefused(() -> this.payments.createIntent(List.of(invoice.id()), STAFF, "test"),
				PaymentRefusedException.Reason.INVOICE_NOT_PAYABLE);
	}

	@Test
	void aReplacementIntentTakesNoAttemptWhileTheLateSuccessOfTheExpiredOneIsAllocated() throws Exception {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView first = this.fixtures.intent(invoice.id());
		PaymentAttemptView late = this.fixtures.start(first.id(), WALLET, "late");
		this.clock.advance(Duration.ofHours(25));
		PaymentIntentView replacement = this.fixtures.intent(invoice.id());
		this.fake.complete(late.id());

		try (InvoiceLock held = InvoiceLock.hold(this.transactionManager, this.jdbc, invoice.id())) {
			// The first intent's money arrives late: EXPIRED -> PAID, and its allocation waits.
			inEthiopia(() -> this.payments.verify(late.id()));
			assertThat(this.fixtures.intentNow(first.id()).status()).isEqualTo(PaymentIntentStatus.PAID);

			assertRefused(() -> this.payments.startAttempt(replacement.id(), CARD, "second", STAFF, "test"),
					PaymentRefusedException.Reason.PAYMENT_BEING_ALLOCATED);
			// The replacement still holds the invoice's slot, so no third intent either.
			assertRefused(() -> this.payments.createIntent(List.of(invoice.id()), STAFF, "test"),
					PaymentRefusedException.Reason.INVOICE_HAS_OPEN_INTENT);
		}
		this.fixtures.awaitQuiet();

		assertThat(this.fixtures.intentNow(first.id()).status()).isEqualTo(PaymentIntentStatus.ALLOCATED);
		assertThat(inEthiopia(() -> this.payments.attempts(replacement.id()))).isEmpty();
		assertRefused(() -> this.payments.startAttempt(replacement.id(), CARD, "after", STAFF, "test"),
				PaymentRefusedException.Reason.INVOICE_NOT_PAYABLE);
	}

	@Test
	void theDatabaseRefusesAnInvoiceSlotHeldByAnIntentThatIsNotOpen() {
		PaymentIntentView intent = intentOf("1250.00");

		assertThatThrownBy(() -> this.jdbc
			.sql("UPDATE payment_intents SET status = 'EXPIRED' WHERE id = :id AND market_id = :market")
			.param("id", intent.id())
			.param("market", ETHIOPIA)
			.update()).hasMessageContaining("still holds an open invoice slot");
		assertThat(this.fixtures.intentNow(intent.id()).status()).isEqualTo(PaymentIntentStatus.OPEN);
	}

	// --- Attempts ---

	@Test
	void anAttemptIsRecordedBeforeTheGatewayIsCalledAndReturnsTheCheckout() {
		PaymentIntentView intent = intentOf("1250.00");

		PaymentAttemptView attempt = this.fixtures.start(intent.id(), WALLET, "key-1");

		assertThat(attempt.status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(attempt.gateway()).isEqualTo(FakePaymentGateway.ID);
		assertThat(attempt.method()).isEqualTo(WALLET);
		assertThat(attempt.checkoutUrl()).isNotNull();
		assertThat(attempt.gatewayTransactionId()).startsWith("fake_tx_");
		assertThat(this.fake.payment(attempt.id())).hasValueSatisfying(payment -> {
			assertThat(payment.amount()).isEqualTo(Money.of("1250.00", "ETB"));
			// Sent at the currency's exponent, not at the column's 4 decimals.
			assertThat(payment.amount().amount().toPlainString()).isEqualTo("1250.00");
			assertThat(payment.creationRequests()).isEqualTo(1);
		});
		assertThat(attemptHistory(attempt.id())).containsExactly("CREATED", "PENDING");
	}

	@Test
	void retryingWithTheSameIdempotencyKeyNeverStartsASecondCharge() {
		PaymentIntentView intent = intentOf("1250.00");
		// The gateway creates the payment but its answer is lost: the outcome is unknown.
		this.fake.loseNextCreationAnswer(new GatewayException("timeout", false, "timeout"));

		assertThatThrownBy(() -> this.fixtures.start(intent.id(), WALLET, "retry-key"))
			.isInstanceOf(PaymentGatewayUnavailableException.class);
		List<PaymentAttemptView> afterTimeout = inEthiopia(() -> this.payments.attempts(intent.id()));
		assertThat(afterTimeout).singleElement()
			.satisfies(attempt -> assertThat(attempt.status()).isEqualTo(PaymentAttemptStatus.CREATED));
		UUID attemptId = afterTimeout.getFirst().id();

		PaymentAttemptView retried = this.fixtures.start(intent.id(), WALLET, "retry-key");
		PaymentAttemptView again = this.fixtures.start(intent.id(), WALLET, "retry-key");

		assertThat(retried.id()).isEqualTo(attemptId);
		assertThat(retried.status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(again.id()).isEqualTo(attemptId);
		assertThat(inEthiopia(() -> this.payments.attempts(intent.id()))).hasSize(1);
		// One payment at the gateway: the retry sent the same gateway idempotency key, and the
		// attempt already pending was not sent again.
		assertThat(this.fake.payment(attemptId)).hasValueSatisfying(payment -> {
			assertThat(payment.creationRequests()).isEqualTo(2);
			assertThat(payment.transactionId()).isEqualTo(retried.gatewayTransactionId());
		});
		assertRefused(() -> this.payments.startAttempt(intent.id(), CARD, "retry-key", STAFF, "test"),
				PaymentRefusedException.Reason.IDEMPOTENCY_KEY_REUSED);
	}

	@Test
	void anUnacknowledgedAttemptIsNotRetriedOnceItsIntentIsPaid() {
		PaymentIntentView intent = intentOf("1250.00");
		this.fake.loseNextCreationAnswer(new GatewayException("timeout", false, "timeout"));
		assertThatThrownBy(() -> this.fixtures.start(intent.id(), WALLET, "lost"))
			.isInstanceOf(PaymentGatewayUnavailableException.class);
		UUID lost = inEthiopia(() -> this.payments.attempts(intent.id())).getFirst().id();
		PaymentAttemptView paying = this.fixtures.start(intent.id(), CARD, "pays");
		this.fake.complete(paying.id());
		inEthiopia(() -> this.payments.customerReturned(paying.id()));
		this.fixtures.awaitQuiet();
		assertThat(this.fixtures.intentNow(intent.id()).status()).isEqualTo(PaymentIntentStatus.ALLOCATED);

		assertRefused(() -> this.payments.startAttempt(intent.id(), WALLET, "lost", STAFF, "test"),
				PaymentRefusedException.Reason.INTENT_NOT_OPEN);
		// The gateway was not asked again: no second checkout for a paid intent.
		assertThat(this.fake.payment(lost)).hasValueSatisfying(
				payment -> assertThat(payment.creationRequests()).isEqualTo(1));
		assertThat(this.fixtures.attemptNow(lost).status()).isEqualTo(PaymentAttemptStatus.CREATED);
	}

	@Test
	void anUnacknowledgedAttemptIsNotRetriedOnceItsIntentHasExpired() {
		PaymentIntentView intent = intentOf("1250.00");
		this.fake.loseNextCreationAnswer(new GatewayException("timeout", false, "timeout"));
		assertThatThrownBy(() -> this.fixtures.start(intent.id(), WALLET, "late-retry"))
			.isInstanceOf(PaymentGatewayUnavailableException.class);
		this.clock.advance(Duration.ofHours(25));

		assertRefused(() -> this.payments.startAttempt(intent.id(), WALLET, "late-retry", STAFF, "test"),
				PaymentRefusedException.Reason.INTENT_NOT_OPEN);
	}

	@Test
	void anAttemptIsRefusedWhenAnInvoiceNoLongerOwesWhatTheIntentPays() {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView intent = this.fixtures.intent(invoice.id());
		// Finance records part of the invoice paid another way (a bank transfer).
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("250.00", "ETB")),
				Actor.system("test-finance"), "test"));

		assertRefused(() -> this.payments.startAttempt(intent.id(), WALLET, "stale", STAFF, "test"),
				PaymentRefusedException.Reason.INVOICE_NOT_PAYABLE);
		assertThat(inEthiopia(() -> this.payments.attempts(intent.id()))).isEmpty();
	}

	@Test
	void concurrentRequestsWithOneIdempotencyKeyMakeOneAttempt() throws Exception {
		PaymentIntentView intent = intentOf("1250.00");
		int threads = 4;
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		try {
			List<Future<UUID>> results = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				results.add(executor.submit(() -> {
					start.await();
					return this.fixtures.start(intent.id(), WALLET, "same-key").id();
				}));
			}
			start.countDown();
			Set<UUID> attempts = new HashSet<>();
			for (Future<UUID> result : results) {
				attempts.add(result.get(30, TimeUnit.SECONDS));
			}
			assertThat(attempts).hasSize(1);
			assertThat(this.fake.payment(attempts.iterator().next())).isPresent();
			assertThat(inEthiopia(() -> this.payments.attempts(intent.id()))).hasSize(1);
		}
		finally {
			executor.shutdownNow();
		}
	}

	@Test
	void aGatewayRefusalFailsTheAttemptAndAnotherAttemptCanFollow() {
		PaymentIntentView intent = intentOf("1250.00");
		this.fake.failNextCreation(new GatewayException("refused", true, "method-unavailable"));

		PaymentAttemptView refused = this.fixtures.start(intent.id(), WALLET, "first");
		PaymentAttemptView next = this.fixtures.start(intent.id(), CARD, "second");

		assertThat(refused.status()).isEqualTo(PaymentAttemptStatus.FAILED);
		assertThat(refused.failureCode()).isEqualTo("method-unavailable");
		assertThat(next.status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(this.fixtures.intentNow(intent.id()).status()).isEqualTo(PaymentIntentStatus.OPEN);
	}

	@Test
	void attemptsNeedAnOfferedMethodAnOpenIntentAndNoSurroundingTransaction() {
		PaymentIntentView intent = intentOf("1250.00");
		assertRefused(() -> this.payments.startAttempt(intent.id(), "telebirr", "k", STAFF, "test"),
				PaymentRefusedException.Reason.METHOD_NOT_AVAILABLE);
		assertRefused(() -> this.payments.startAttempt(intent.id(), WALLET, "k", OTHER_CUSTOMER, "customer-app"),
				PaymentRefusedException.Reason.ACTOR_NOT_ALLOWED);
		assertThatThrownBy(() -> inEthiopia(() -> new TransactionTemplate(this.transactionManager)
			.execute(status -> this.payments.startAttempt(intent.id(), WALLET, "k", STAFF, "test"))))
			.isInstanceOf(IllegalTransactionStateException.class);

		this.clock.advance(Duration.ofHours(25));
		assertRefused(() -> this.payments.startAttempt(intent.id(), WALLET, "late", STAFF, "test"),
				PaymentRefusedException.Reason.INTENT_NOT_OPEN);
	}

	// --- Confirmation ---

	@Test
	void theCustomersReturnAloneNeverMarksThePaymentSuccessful() {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView intent = this.fixtures.intent(invoice.id());
		PaymentAttemptView attempt = this.fixtures.start(intent.id(), WALLET, "return");

		// The customer is redirected back as if the payment succeeded, but the gateway has not
		// confirmed it: the server-side verify answers pending.
		inEthiopia(() -> this.payments.customerReturned(attempt.id()));
		this.fixtures.awaitQuiet();

		assertThat(this.fixtures.attemptNow(attempt.id()).status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(this.fixtures.intentNow(intent.id()).status()).isEqualTo(PaymentIntentStatus.OPEN);
		assertThat(this.fixtures.invoiceNow(invoice.id()).status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(this.fixtures.ledgerPostings(attempt.id())).isEmpty();

		// Once the gateway has the payment, the same return is confirmed server-side.
		this.fake.complete(attempt.id());
		inEthiopia(() -> this.payments.customerReturned(attempt.id()));
		this.fixtures.awaitQuiet();

		PaymentIntentView paid = this.fixtures.intentNow(intent.id());
		assertThat(this.fixtures.attemptNow(attempt.id()).status()).isEqualTo(PaymentAttemptStatus.SUCCEEDED);
		assertThat(paid.status()).isEqualTo(PaymentIntentStatus.ALLOCATED);
		assertThat(paid.paidAttemptId()).isEqualTo(attempt.id());
		assertThat(this.fixtures.invoiceNow(invoice.id()).status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(inEthiopia(() -> this.invoices.allocations(invoice.id()))).singleElement()
			.satisfies(allocation -> assertThat(allocation.paymentId()).isEqualTo(attempt.id()));
		assertThat(this.fixtures.ledgerPostings(attempt.id())).containsExactly("payment-received");
		assertThat(inEthiopia(() -> this.payments.history(intent.id()))).extracting(entry -> entry.newStatus())
			.containsExactly("OPEN", "PAID", "ALLOCATED");
		assertThat(this.jdbc.sql("SELECT status FROM shared_timer WHERE target_id = :id AND action = :action")
			.param("id", intent.id())
			.param("action", PaymentService.EXPIRE_ACTION)
			.query(String.class)
			.single()).isEqualTo("CANCELLED");
	}

	@Test
	void aConfirmedFailureFailsTheAttemptAndLeavesTheIntentOpen() {
		PaymentIntentView intent = intentOf("1250.00");
		PaymentAttemptView attempt = this.fixtures.start(intent.id(), WALLET, "fails");
		this.fake.fail(attempt.id());

		inEthiopia(() -> this.payments.customerReturned(attempt.id()));
		this.fixtures.awaitQuiet();

		PaymentAttemptView failed = this.fixtures.attemptNow(attempt.id());
		assertThat(failed.status()).isEqualTo(PaymentAttemptStatus.FAILED);
		assertThat(failed.failureCode()).isEqualTo(FakePaymentGateway.DECLINED);
		assertThat(this.fixtures.intentNow(intent.id()).status()).isEqualTo(PaymentIntentStatus.OPEN);
	}

	@Test
	void aSuccessForAnotherAmountIsNeverAccepted() {
		PaymentIntentView intent = intentOf("1250.00");
		PaymentAttemptView attempt = this.fixtures.start(intent.id(), WALLET, "amount");

		GatewayVerification wrongAmount = new GatewayVerification(GatewayPaymentStatus.SUCCEEDED, attempt.id(),
				Money.of("1.00", "ETB"), attempt.gatewayTransactionId(), null);

		apply(attempt.id(), wrongAmount);
		apply(attempt.id(), wrongAmount);

		assertThat(this.fixtures.attemptNow(attempt.id()).status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(this.fixtures.intentNow(intent.id()).status()).isEqualTo(PaymentIntentStatus.OPEN);
		assertThat(this.fixtures.ledgerPostings(attempt.id())).isEmpty();
		// What the gateway reported is kept for reconciliation, and reported once per distinct report.
		assertThat(this.jdbc.sql("SELECT reported_amount::text || ' ' || reported_currency FROM payment_attempts "
				+ "WHERE id = :id AND amount_mismatch_at IS NOT NULL")
			.param("id", attempt.id())
			.query(String.class)
			.single()).isEqualTo("1.00 ETB");
		assertThat(this.events.mismatchesOf(attempt.id())).singleElement().satisfies(event -> {
			assertThat(event.intentId()).isEqualTo(intent.id());
			assertThat(event.marketId()).isEqualTo(ETHIOPIA);
			assertThat(event.gateway()).isEqualTo(FakePaymentGateway.ID);
		});

		apply(attempt.id(), new GatewayVerification(GatewayPaymentStatus.SUCCEEDED, attempt.id(),
				Money.of("1250.00", "USD"), attempt.gatewayTransactionId(), null));
		assertThat(this.events.mismatchesOf(attempt.id())).hasSize(2);
		assertThat(this.fixtures.attemptNow(attempt.id()).status()).isEqualTo(PaymentAttemptStatus.PENDING);
	}

	@Test
	void aVerifyAnswerAboutAnotherPaymentIsIgnored() {
		PaymentIntentView intent = intentOf("1250.00");
		PaymentAttemptView attempt = this.fixtures.start(intent.id(), WALLET, "other-reference");

		apply(attempt.id(), new GatewayVerification(GatewayPaymentStatus.SUCCEEDED, UuidV7.next(),
				Money.of("1250.00", "ETB"), attempt.gatewayTransactionId(), null));

		assertThat(this.fixtures.attemptNow(attempt.id()).status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(this.fixtures.intentNow(intent.id()).status()).isEqualTo(PaymentIntentStatus.OPEN);
	}

	@Test
	void aWebhookIsOnlyForTheAttemptsOfItsOwnGateway() {
		PaymentIntentView intent = intentOf("1250.00");
		PaymentAttemptView attempt = this.fixtures.start(intent.id(), WALLET, "webhook-gateway");

		assertThat(inEthiopia(() -> this.payments.webhookReceived(attempt.id(), "other-gateway"))).isFalse();
		assertThat(inEthiopia(() -> this.payments.webhookReceived(UuidV7.next(), FakePaymentGateway.ID))).isFalse();
		assertThat(inEthiopia(() -> this.payments.webhookReceived(attempt.id(), FakePaymentGateway.ID))).isTrue();
	}

	@Test
	void aLateSuccessForInvoicesAnotherIntentPaidIsADuplicate() {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView first = this.fixtures.intent(invoice.id());
		PaymentAttemptView late = this.fixtures.start(first.id(), WALLET, "late");
		this.clock.advance(Duration.ofHours(25));
		// The first intent expired; the customer checks out again and pays the new one.
		PaymentIntentView second = this.fixtures.intent(invoice.id());
		PaymentAttemptView paying = this.fixtures.start(second.id(), CARD, "pays");
		this.fake.complete(paying.id());
		inEthiopia(() -> this.payments.customerReturned(paying.id()));
		this.fixtures.awaitQuiet();
		assertThat(this.fixtures.intentNow(second.id()).status()).isEqualTo(PaymentIntentStatus.ALLOCATED);

		// Then the first attempt's money arrives too.
		this.fake.complete(late.id());
		inEthiopia(() -> this.payments.customerReturned(late.id()));
		this.fixtures.awaitQuiet();

		assertThat(this.fixtures.attemptNow(late.id()).status()).isEqualTo(PaymentAttemptStatus.DUPLICATE);
		assertThat(this.fixtures.intentNow(first.id()).status()).isEqualTo(PaymentIntentStatus.EXPIRED);
		assertThat(this.events.duplicatesOf(first.id())).singleElement().satisfies(event -> {
			assertThat(event.attemptId()).isEqualTo(late.id());
			assertThat(event.cause()).isEqualTo(DuplicatePaymentCaptured.Cause.INVOICES_ALREADY_SETTLED);
		});
		assertThat(this.fixtures.ledgerPostings(late.id())).isEmpty();
		assertThat(inEthiopia(() -> this.invoices.allocations(invoice.id()))).singleElement()
			.satisfies(allocation -> assertThat(allocation.paymentId()).isEqualTo(paying.id()));
	}

	@Test
	void aSuccessForAnInvoiceFinancePaidMeanwhileIsADuplicate() {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView intent = this.fixtures.intent(invoice.id());
		PaymentAttemptView attempt = this.fixtures.start(intent.id(), WALLET, "finance-paid");
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("1250.00", "ETB")),
				Actor.system("test-finance"), "test"));
		this.fake.complete(attempt.id());

		inEthiopia(() -> this.payments.customerReturned(attempt.id()));
		this.fixtures.awaitQuiet();

		assertThat(this.fixtures.attemptNow(attempt.id()).status()).isEqualTo(PaymentAttemptStatus.DUPLICATE);
		assertThat(this.fixtures.intentNow(intent.id()).status()).isEqualTo(PaymentIntentStatus.OPEN);
		assertThat(this.events.duplicatesOf(intent.id())).singleElement()
			.satisfies(event -> assertThat(event.cause()).isEqualTo(DuplicatePaymentCaptured.Cause.INVOICES_ALREADY_SETTLED));
		assertThat(this.fixtures.ledgerPostings(attempt.id())).isEmpty();
	}

	@Test
	void aPaymentBillingRefusesToAllocateIsLeftForFinance() {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView intent = this.fixtures.intent(invoice.id());
		PaymentAttemptView attempt = this.fixtures.start(intent.id(), WALLET, "refused");
		this.fake.complete(attempt.id());

		// The success is confirmed while the invoice still owes it all, and finance records part of it
		// paid another way (a bank transfer) before the payment is allocated: billing then refuses
		// the allocation as an overpayment.
		inEthiopia(() -> new TransactionTemplate(this.transactionManager).executeWithoutResult(status -> {
			this.payments.applyVerification(attempt.id(), FakePaymentGateway.ID, this.fake.verify(
					new GatewayPaymentLookup(PaymentFixtures.MARKET,
							attempt.id(), attempt.gatewayTransactionId())));
			this.invoices.allocatePayment(PaymentToAllocate.toOne(UuidV7.next(), invoice.id(), Money.of("250.00", "ETB")),
					Actor.system("test-finance"), "test");
		}));
		this.fixtures.awaitQuiet();

		PaymentIntentView refused = this.fixtures.intentNow(intent.id());
		assertThat(this.fixtures.attemptNow(attempt.id()).status()).isEqualTo(PaymentAttemptStatus.SUCCEEDED);
		assertThat(refused.status()).isEqualTo(PaymentIntentStatus.ALLOCATION_REFUSED);
		assertThat(refused.allocationRefusal()).isEqualTo(BillingRefusedException.Reason.SHARE_EXCEEDS_BALANCE.name());
		assertThat(this.fixtures.ledgerPostings(attempt.id())).containsExactly("payment-received");
		assertThat(this.events.refusedAllocationsOf(intent.id())).singleElement().satisfies(event -> {
			assertThat(event.paymentId()).isEqualTo(attempt.id());
			assertThat(event.reason()).isEqualTo(BillingRefusedException.Reason.SHARE_EXCEEDS_BALANCE.name());
		});
		// Refused, the payment no longer waits for allocation, and the invoice still owes the rest.
		PaymentIntentView rest = this.fixtures.intent(invoice.id());
		assertThat(rest.amount()).isEqualTo(Money.of("1000.00", "ETB"));
	}

	@Test
	void aPaymentInACurrencyWithoutDecimalsIsSentWithoutDecimals() {
		AgreementView ugandaOrder = this.billing.oneTimeOrderInUganda(LocalDate.of(2029, 2, 20));
		InvoiceView draft = inUganda(() -> this.invoices.createDraft(ugandaOrder.id(),
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of("85000", "UGX"))), STAFF, "test"));
		InvoiceView invoice = inUganda(() -> this.invoices.issue(draft.id(), STAFF, "test"));
		PaymentIntentView intent = inUganda(() -> this.payments.createIntent(List.of(invoice.id()), STAFF, "test"));
		this.fixtures.track(intent.id());

		PaymentAttemptView attempt = inUganda(
				() -> this.payments.startAttempt(intent.id(), WALLET, "ugx", STAFF, "test"));

		assertThat(this.fake.payment(attempt.id())).hasValueSatisfying(
				payment -> assertThat(payment.amount().amount().toPlainString()).isEqualTo("85000"));
	}

	// --- Helpers ---

	/**
	 * Holds the invoice's row lock in another transaction until closed, so billing's allocation of
	 * a payment to it waits: a captured payment stays PAID, not yet allocated.
	 */
	private static final class InvoiceLock implements AutoCloseable {

		private final CountDownLatch release = new CountDownLatch(1);

		private final ExecutorService executor = Executors.newSingleThreadExecutor();

		private final Future<?> holder;

		private InvoiceLock(PlatformTransactionManager transactions, JdbcClient jdbc, UUID invoiceId)
				throws Exception {
			CountDownLatch locked = new CountDownLatch(1);
			this.holder = this.executor.submit(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
				jdbc.sql("SELECT id FROM invoices WHERE id = :id FOR UPDATE").param("id", invoiceId).query(UUID.class).single();
				locked.countDown();
				try {
					this.release.await(60, TimeUnit.SECONDS);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			}));
			if (!locked.await(30, TimeUnit.SECONDS)) {
				throw new IllegalStateException("The invoice lock was not taken");
			}
		}

		static InvoiceLock hold(PlatformTransactionManager transactions, JdbcClient jdbc, UUID invoiceId)
				throws Exception {
			return new InvoiceLock(transactions, jdbc, invoiceId);
		}

		@Override
		public void close() throws Exception {
			this.release.countDown();
			try {
				this.holder.get(30, TimeUnit.SECONDS);
			}
			finally {
				this.executor.shutdownNow();
			}
		}

	}

	private void apply(UUID attemptId, GatewayVerification answer) {
		inEthiopia(() -> new TransactionTemplate(this.transactionManager).executeWithoutResult(
				status -> this.payments.applyVerification(attemptId, FakePaymentGateway.ID, answer)));
	}

	private PaymentIntentView intentOf(String amount) {
		return this.fixtures.intent(this.fixtures.issuedInvoice(this.order, amount).id());
	}

	private List<String> attemptHistory(UUID attemptId) {
		return this.jdbc
			.sql("SELECT new_status FROM status_history WHERE record_type = :type AND record_id = :id "
					+ "AND market_id = :market ORDER BY record_seq")
			.param("type", PaymentRecords.PAYMENT_ATTEMPT)
			.param("id", attemptId)
			.param("market", ETHIOPIA)
			.query(String.class)
			.list();
	}

	private static void assertRefused(Supplier<?> operation, PaymentRefusedException.Reason reason) {
		assertThatThrownBy(() -> inEthiopia(operation)).isInstanceOfSatisfying(PaymentRefusedException.class,
				refused -> assertThat(refused.reason()).isEqualTo(reason));
	}

}
