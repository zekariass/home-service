package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.PaymentFixtures.CARD;
import static com.homeservice.api.billing.PaymentFixtures.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.time.TestClock;

/**
 * Plan P0.28: "Two concurrent successful attempts on one intent never both succeed" (Design §10.5:
 * "only one attempt can succeed for each intent"), against PostgreSQL.
 */
@IntegrationTest
class OneSuccessPerIntentIntegrationTest {

	static final Instant NOW = Instant.parse("2029-02-12T07:00:00Z");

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
		this.order = this.billing.oneTimeOrder(LocalDate.of(2029, 2, 27), PAYER);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.billing.deleteCreated();
		this.clock.useSystemTime();
	}

	/**
	 * The customer approved two attempts (two mobile-money prompts) and the gateway confirms both at
	 * the same moment: one pays the intent, the other is a duplicate, and the payment is allocated
	 * and posted once.
	 */
	@RepeatedTest(3)
	void twoConcurrentConfirmedSuccessesNeverBothSucceed() throws Exception {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView intent = this.fixtures.intent(invoice.id());
		PaymentAttemptView first = this.fixtures.start(intent.id(), WALLET, "prompt-1");
		PaymentAttemptView second = this.fixtures.start(intent.id(), CARD, "prompt-2");
		this.fake.complete(first.id());
		this.fake.complete(second.id());

		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			List<Future<?>> results = new ArrayList<>();
			for (UUID attemptId : List.of(first.id(), second.id())) {
				results.add(executor.submit(() -> {
					start.await();
					inEthiopia(() -> this.payments.verify(attemptId));
					return null;
				}));
			}
			start.countDown();
			for (Future<?> result : results) {
				result.get(30, TimeUnit.SECONDS);
			}
		}
		finally {
			executor.shutdownNow();
		}
		this.fixtures.awaitQuiet();

		List<PaymentAttemptStatus> statuses = List.of(this.fixtures.attemptNow(first.id()).status(),
				this.fixtures.attemptNow(second.id()).status());
		assertThat(statuses).containsExactlyInAnyOrder(PaymentAttemptStatus.SUCCEEDED, PaymentAttemptStatus.DUPLICATE);
		UUID winner = (statuses.getFirst() == PaymentAttemptStatus.SUCCEEDED) ? first.id() : second.id();
		UUID duplicate = winner.equals(first.id()) ? second.id() : first.id();
		PaymentIntentView paid = this.fixtures.intentNow(intent.id());
		assertThat(paid.status()).isEqualTo(PaymentIntentStatus.ALLOCATED);
		assertThat(paid.paidAttemptId()).isEqualTo(winner);
		assertThat(this.fixtures.ledgerPostings(winner)).containsExactly("payment-received");
		assertThat(this.fixtures.ledgerPostings(duplicate)).isEmpty();
		assertThat(inEthiopia(() -> this.invoices.allocations(invoice.id()))).singleElement()
			.satisfies(allocation -> assertThat(allocation.paymentId()).isEqualTo(winner));
		assertThat(this.fixtures.invoiceNow(invoice.id()).status()).isEqualTo(InvoiceStatus.PAID);
	}

	/**
	 * The webhook and the customer's return verify the same attempt at the same moment: it succeeds
	 * once, is not taken for a duplicate of itself, and is allocated and posted once.
	 */
	@RepeatedTest(3)
	void twoConcurrentVerifiesOfOneAttemptConfirmItOnce() throws Exception {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		PaymentIntentView intent = this.fixtures.intent(invoice.id());
		PaymentAttemptView attempt = this.fixtures.start(intent.id(), WALLET, "twice");
		this.fake.complete(attempt.id());

		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			List<Future<?>> results = new ArrayList<>();
			for (int i = 0; i < 2; i++) {
				results.add(executor.submit(() -> {
					start.await();
					inEthiopia(() -> this.payments.verify(attempt.id()));
					return null;
				}));
			}
			start.countDown();
			for (Future<?> result : results) {
				result.get(30, TimeUnit.SECONDS);
			}
		}
		finally {
			executor.shutdownNow();
		}
		this.fixtures.awaitQuiet();

		assertThat(this.fixtures.attemptNow(attempt.id()).status()).isEqualTo(PaymentAttemptStatus.SUCCEEDED);
		assertThat(this.fixtures.intentNow(intent.id()).status()).isEqualTo(PaymentIntentStatus.ALLOCATED);
		assertThat(this.events.duplicatesOf(intent.id())).isEmpty();
		assertThat(this.fixtures.ledgerPostings(attempt.id())).containsExactly("payment-received");
		assertThat(inEthiopia(() -> this.invoices.allocations(invoice.id()))).singleElement()
			.satisfies(allocation -> assertThat(allocation.paymentId()).isEqualTo(attempt.id()));
		assertThat(inEthiopia(() -> this.payments.history(intent.id()))).extracting(entry -> entry.newStatus())
			.containsExactly("OPEN", "PAID", "ALLOCATED");
	}

	/** The database refuses a second succeeded attempt on an intent, whatever the application does. */
	@Test
	void theDatabaseRefusesASecondSucceededAttempt() {
		PaymentIntentView intent = this.fixtures.intent(this.fixtures.issuedInvoice(this.order, "1250.00").id());
		PaymentAttemptView first = this.fixtures.start(intent.id(), WALLET, "db-1");
		PaymentAttemptView second = this.fixtures.start(intent.id(), CARD, "db-2");
		markSucceeded(first.id());

		assertThatThrownBy(() -> markSucceeded(second.id())).isInstanceOf(DataIntegrityViolationException.class)
			.hasMessageContaining("payment_attempts_one_success");
	}

	private void markSucceeded(UUID attemptId) {
		this.jdbc
			.sql("UPDATE payment_attempts SET status = 'SUCCEEDED', confirmed_at = :now "
					+ "WHERE id = :id AND market_id = :market")
			.param("now", java.sql.Timestamp.from(NOW))
			.param("id", attemptId)
			.param("market", ETHIOPIA)
			.update();
	}

}
