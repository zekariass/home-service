package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.PaymentFixtures.WALLET;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.billing.payment.persistence.PaymentAttemptEntity;
import com.homeservice.api.billing.payment.persistence.PaymentAttemptRepository;
import com.homeservice.api.billing.payment.persistence.PaymentIntentEntity;
import com.homeservice.api.billing.payment.persistence.PaymentIntentRepository;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;

/**
 * Every row, guard and disallowed actor of the payment intent and payment attempt tables, and every
 * (status, event) pair without a row, run through {@link PaymentService} against real records:
 * status and history commit together.
 */
@IntegrationTest
class PaymentLifecycleIntegrationTest {

	static final Instant NOW = Instant.parse("2029-04-02T07:00:00Z");

	@LocalServerPort
	int port;

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	PaymentService payments;

	@Autowired
	PaymentIntentRepository intents;

	@Autowired
	PaymentAttemptRepository attempts;

	@Autowired
	FakePaymentGateway fake;

	@Autowired
	StatusHistory history;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	TestClock clock;

	BillingFixtures billing;

	PaymentFixtures fixtures;

	@Nullable AgreementView order;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.billing = new BillingFixtures(this.agreements, this.jdbc);
		this.fixtures = new PaymentFixtures(this.invoices, this.payments, this.fake, this.jdbc, this.port);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.billing.deleteCreated();
		this.clock.useSystemTime();
	}

	@TestFactory
	Stream<DynamicNode> theAttemptTable() {
		return TransitionTableTestFactory.forTable(PaymentAttemptLifecycle.TABLE, new AttemptFixtures())
			.executor((from, event, actor, context) -> {
				UUID attemptId = attemptIn(from);

				TransitionResult<PaymentAttemptStatus, PaymentAttemptEvent> result = inTransaction(() -> {
					PaymentAttemptEntity attempt = this.attempts.lockById(attemptId).orElseThrow();
					if (event == PaymentAttemptEvent.CONFIRM_SUCCESS
							|| event == PaymentAttemptEvent.CONFIRM_DUPLICATE_SUCCESS) {
						attempt.recordConfirmation(NOW);
					}
					return this.payments.applyAttempt(attempt, event, actor, context, null);
				});

				assertThat(this.fixtures.attemptNow(attemptId).status()).isEqualTo(result.to());
				assertThat(lastEntry(PaymentRecords.PAYMENT_ATTEMPT, attemptId).newStatus())
					.isEqualTo(result.to().name());
				return result;
			})
			.tests();
	}

	@TestFactory
	Stream<DynamicNode> theIntentTable() {
		return TransitionTableTestFactory.forTable(PaymentIntentLifecycle.TABLE, new IntentFixtures())
			.executor((from, event, actor, context) -> {
				IntentInState intent = intentIn(from);

				TransitionResult<PaymentIntentStatus, PaymentIntentEvent> result = inTransaction(() -> {
					PaymentIntentEntity entity = this.intents.lockById(intent.intentId()).orElseThrow();
					if (event == PaymentIntentEvent.PAY && entity.getPaidAttemptId() == null) {
						entity.recordPaidBy(intent.attemptId(), NOW);
					}
					if (event == PaymentIntentEvent.REFUSE_ALLOCATION && entity.getAllocationRefusal() == null) {
						entity.recordAllocationRefusal("TEST");
					}
					return this.payments.applyIntent(entity, event, actor, null);
				});

				assertThat(this.fixtures.intentNow(intent.intentId()).status()).isEqualTo(result.to());
				assertThat(lastEntry(PaymentRecords.PAYMENT_INTENT, intent.intentId()).newStatus())
					.isEqualTo(result.to().name());
				if (event == PaymentIntentEvent.PAY) {
					assertThat(this.fixtures.ledgerPostings(intent.attemptId())).containsExactly("payment-received");
					assertThat(scheduledExpiryTimers(intent.intentId())).isZero();
				}
				return result;
			})
			.tests();
	}

	static final class AttemptFixtures implements
			TransitionTableTestFactory.Fixtures<PaymentAttemptStatus, PaymentAttemptEvent, PaymentAttemptLifecycle.Context> {

		@Override
		public PaymentAttemptLifecycle.Context passingContext(
				Transition<PaymentAttemptStatus, PaymentAttemptEvent, PaymentAttemptLifecycle.Context> row) {
			if (!row.isGuarded()) {
				return PaymentAttemptLifecycle.Context.NONE;
			}
			return switch (row.guard().name()) {
				case "not-settled" -> new PaymentAttemptLifecycle.Context(false);
				case "already-settled" -> new PaymentAttemptLifecycle.Context(true);
				case "not-found-after-grace" -> new PaymentAttemptLifecycle.Context(false, true);
				default -> throw new IllegalArgumentException("Unknown guard " + row.guard().name());
			};
		}

		@Override
		public Optional<PaymentAttemptLifecycle.Context> failingContext(
				Transition<PaymentAttemptStatus, PaymentAttemptEvent, PaymentAttemptLifecycle.Context> row) {
			return Optional.of(switch (row.guard().name()) {
				case "not-settled" -> new PaymentAttemptLifecycle.Context(true);
				case "already-settled" -> new PaymentAttemptLifecycle.Context(false);
				case "not-found-after-grace" -> new PaymentAttemptLifecycle.Context(false, false);
				default -> throw new IllegalArgumentException("Unknown guard " + row.guard().name());
			});
		}

		@Override
		public PaymentAttemptLifecycle.Context anyContext(PaymentAttemptStatus state, PaymentAttemptEvent event) {
			return PaymentAttemptLifecycle.Context.NONE;
		}

	}

	static final class IntentFixtures implements
			TransitionTableTestFactory.Fixtures<PaymentIntentStatus, PaymentIntentEvent, PaymentIntentLifecycle.Context> {

		@Override
		public PaymentIntentLifecycle.Context passingContext(
				Transition<PaymentIntentStatus, PaymentIntentEvent, PaymentIntentLifecycle.Context> row) {
			return PaymentIntentLifecycle.Context.NONE;
		}

		@Override
		public PaymentIntentLifecycle.Context anyContext(PaymentIntentStatus state, PaymentIntentEvent event) {
			return PaymentIntentLifecycle.Context.NONE;
		}

	}

	/**
	 * A fresh attempt in {@code status}, of its own intent and invoice (so a success never meets
	 * another one, and an invoice has one open intent).
	 */
	private UUID attemptIn(PaymentAttemptStatus status) {
		PaymentIntentView intent = this.fixtures.intent(this.fixtures.issuedInvoice(order(), "1250.00").id());
		UUID attemptId = createdAttempt(intent.id());
		if (status != PaymentAttemptStatus.CREATED) {
			this.jdbc.sql("UPDATE payment_attempts SET status = :status, confirmed_at = :confirmed "
					+ "WHERE id = :id AND market_id = :market")
				.param("status", status.name())
				.param("confirmed", (status == PaymentAttemptStatus.SUCCEEDED || status == PaymentAttemptStatus.DUPLICATE)
						? Timestamp.from(NOW) : null)
				.param("id", attemptId)
				.param("market", ETHIOPIA)
				.update();
			continueHistory(PaymentRecords.PAYMENT_ATTEMPT, attemptId, PaymentAttemptStatus.CREATED.name(),
					status.name());
		}
		return attemptId;
	}

	/**
	 * A fresh intent in {@code status}, with an attempt: the one that paid it when it is paid, or one
	 * that can pay it. Each has its own invoice, because paying an intent allocates its invoice.
	 */
	private IntentInState intentIn(PaymentIntentStatus status) {
		PaymentIntentView intent = this.fixtures.intent(this.fixtures.issuedInvoice(order(), "1250.00").id());
		UUID attemptId = createdAttempt(intent.id());
		if (status != PaymentIntentStatus.OPEN) {
			boolean paid = status.isPaid();
			// Out of OPEN, the intent holds no invoice slot (the database checks it at commit).
			this.jdbc.sql("UPDATE payment_intent_invoices SET open_invoice_id = NULL WHERE intent_id = :id "
					+ "AND market_id = :market")
				.param("id", intent.id())
				.param("market", ETHIOPIA)
				.update();
			this.jdbc.sql("UPDATE payment_intents SET status = :status, paid_attempt_id = :attempt, paid_at = :paidAt, "
					+ "allocation_refusal = :refusal WHERE id = :id AND market_id = :market")
				.param("status", status.name())
				.param("attempt", paid ? attemptId : null)
				.param("paidAt", paid ? Timestamp.from(NOW) : null)
				.param("refusal", (status == PaymentIntentStatus.ALLOCATION_REFUSED) ? "TEST" : null)
				.param("id", intent.id())
				.param("market", ETHIOPIA)
				.update();
			continueHistory(PaymentRecords.PAYMENT_INTENT, intent.id(), PaymentIntentStatus.OPEN.name(), status.name());
		}
		return new IntentInState(intent.id(), attemptId);
	}

	record IntentInState(UUID intentId, UUID attemptId) {
	}

	private UUID createdAttempt(UUID intentId) {
		return inTransaction(() -> {
			PaymentAttemptEntity attempt = this.attempts
				.save(new PaymentAttemptEntity(intentId, WALLET, FakePaymentGateway.ID, "lifecycle-" + UUID.randomUUID(),
						PaymentCustomerAction.APPROVE_ON_PHONE));
			this.history.recordTransition(StatusChange.created(PaymentRecords.PAYMENT_ATTEMPT, attempt.id(),
					MarketScope.require(), attempt.getStatus(), "START", STAFF, "test", null, NOW));
			return attempt.id();
		});
	}

	private AgreementView order() {
		if (this.order == null) {
			this.order = this.billing.oneTimeOrder(LocalDate.of(2029, 4, 20), PAYER);
		}
		return this.order;
	}

	/** A history row continuing the record's timeline, as earlier transitions would have left it. */
	private void continueHistory(String recordType, UUID recordId, String current, String target) {
		inTransaction(() -> this.history.recordTransition(new StatusChange(recordType, recordId, ETHIOPIA, current,
				target, "TEST_SETUP", STAFF, "test", "test setup", NOW)));
	}

	private StatusHistoryEntry lastEntry(String recordType, UUID recordId) {
		return inEthiopia(() -> this.history.timeline(ETHIOPIA, recordType, recordId)).getLast();
	}

	private long scheduledExpiryTimers(UUID intentId) {
		return this.jdbc.sql("SELECT count(*) FROM shared_timer WHERE target_id = :id AND status = 'SCHEDULED'")
			.param("id", intentId)
			.query(Long.class)
			.single();
	}

	private <T> T inTransaction(Supplier<T> work) {
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
		return inEthiopia(() -> transaction.execute(status -> work.get()));
	}

}
