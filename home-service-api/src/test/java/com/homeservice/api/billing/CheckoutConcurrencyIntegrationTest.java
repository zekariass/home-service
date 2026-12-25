package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.PaymentFixtures.CARD;
import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * Concurrent starts against PostgreSQL (Plan P1.D1, "without duplicate charges"): starts for one
 * invoice are serialised, so two customers' taps (or a double tap, or a retry racing the first
 * request) never both start a charge. Every amount is illustrative (Design §5.2).
 */
@IntegrationTest
class CheckoutConcurrencyIntegrationTest {

	static final Instant NOW = Instant.parse("2029-07-02T07:00:00Z");

	static final int CALLERS = 4;

	@LocalServerPort
	int port;

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	PaymentService payments;

	@Autowired
	CheckoutService checkout;

	@Autowired
	FakePaymentGateway fake;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	TestClock clock;

	BillingFixtures billing;

	PaymentFixtures fixtures;

	AgreementView order;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		CheckoutIntegrationTest.clearRateLimits(this.redis);
		this.billing = new BillingFixtures(this.agreements, this.jdbc);
		this.fixtures = new PaymentFixtures(this.invoices, this.payments, this.fake, this.jdbc, this.port);
		this.order = this.billing.oneTimeOrder(LocalDate.of(2029, 7, 12), PAYER);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.billing.deleteCreated();
		this.clock.useSystemTime();
	}

	/** Different keys at once: one attempt, and every other caller is warned before a second charge. */
	@RepeatedTest(3)
	void concurrentStartsWithDifferentKeysStartOneCharge() throws Exception {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");

		List<Object> outcomes = race(index -> "key-race-different-" + index + "-" + invoice.id().toString().substring(0, 8),
				invoice);

		assertThat(outcomes).filteredOn(AttemptProgressView.class::isInstance).hasSize(1);
		assertThat(outcomes).filteredOn(EarlierPaymentAwaitingException.class::isInstance).hasSize(CALLERS - 1);
		List<UUID> attempts = attemptsOf(invoice);
		assertThat(attempts).hasSize(1);
		assertThat(this.fake.payment(attempts.getFirst()).orElseThrow().creationRequests()).isEqualTo(1);
		assertThat(intentsOf(invoice)).isEqualTo(1);
	}

	/** The same key at once (a double tap, a retry racing the first request): one attempt. */
	@RepeatedTest(3)
	void concurrentStartsWithTheSameKeyStartOneCharge() throws Exception {
		InvoiceView invoice = this.fixtures.issuedInvoice(this.order, "1250.00");
		String key = "key-race-same-" + invoice.id().toString().substring(0, 8);

		List<Object> outcomes = race(index -> key, invoice);

		List<UUID> attempts = attemptsOf(invoice);
		assertThat(attempts).hasSize(1);
		assertThat(outcomes).allSatisfy(outcome -> {
			if (outcome instanceof AttemptProgressView progress) {
				assertThat(progress.attempt().id()).isEqualTo(attempts.getFirst());
			}
			else {
				assertThat(outcome).isInstanceOfSatisfying(PaymentCheckoutConflictException.class, conflict -> assertThat(
						conflict.kind())
					.isEqualTo(PaymentCheckoutConflictException.Kind.REQUEST_IN_PROGRESS));
			}
		});
		assertThat(outcomes).filteredOn(AttemptProgressView.class::isInstance).isNotEmpty();
		assertThat(this.fake.payment(attempts.getFirst()).orElseThrow().creationRequests()).isEqualTo(1);
	}

	/** Each caller's answer, or the exception it got. */
	private List<Object> race(java.util.function.IntFunction<String> keys, InvoiceView invoice) throws Exception {
		CountDownLatch ready = new CountDownLatch(CALLERS);
		CountDownLatch go = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(CALLERS);
		try {
			List<Future<Object>> futures = new ArrayList<>();
			for (int i = 0; i < CALLERS; i++) {
				String key = keys.apply(i);
				futures.add(pool.submit(() -> {
					ready.countDown();
					go.await();
					try {
						return (Object) inEthiopia(() -> this.checkout.startAttempt(invoice.id(), PAYER, key,
								new PaymentAttemptRequest(CARD, Money.of("1250.00", "ETB"), null, false)));
					}
					catch (RuntimeException refused) {
						return refused;
					}
				}));
			}
			ready.await(10, TimeUnit.SECONDS);
			go.countDown();
			List<Object> outcomes = new ArrayList<>();
			for (Future<Object> future : futures) {
				outcomes.add(future.get(60, TimeUnit.SECONDS));
			}
			return outcomes;
		}
		finally {
			pool.shutdownNow();
		}
	}

	private List<UUID> attemptsOf(InvoiceView invoice) {
		return this.jdbc
			.sql("SELECT a.id FROM payment_attempts a JOIN payment_intent_invoices s ON s.intent_id = a.intent_id "
					+ "WHERE s.invoice_id = :invoice")
			.param("invoice", invoice.id())
			.query(UUID.class)
			.list();
	}

	private long intentsOf(InvoiceView invoice) {
		return this.jdbc.sql("SELECT count(*) FROM payment_intent_invoices WHERE invoice_id = :invoice")
			.param("invoice", invoice.id())
			.query(Long.class)
			.single();
	}

}
