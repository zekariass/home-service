package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.PaymentFixtures.CARD;
import static com.homeservice.api.promotions.PromotionsFixtures.etb;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.payment.gateway.GatewayException;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.promotions.CheckoutDiscountService;
import com.homeservice.api.promotions.PromotionCheckoutLockedException;
import com.homeservice.api.promotions.PromotionStateConflictException;
import com.homeservice.api.promotions.PromotionsFixtures;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * An attempt start against what changes beside it (P1.Q1; billing.yaml ATTEMPT START ORDER,
 * promotions.yaml HOLDS AND CHECKOUT): a start that waits for the payer's credit account while the
 * hold is removed, the invoice is credited, or the payer's first booking is paid answers
 * {@code payment-amount-changed} and writes nothing; a remove waiting while the hold is committed
 * answers that it is applied; a start that must verify an earlier attempt
 * first commits nothing of the discounts; and a hold is refused while an attempt is under way.
 * <p>
 * The waits are made deterministic: the test holds the payer's credit account (LOCK ORDER step 3)
 * in a transaction of its own, lets the start run up to it, makes the change in that transaction,
 * and commits. Every amount is illustrative (Design §5.2).
 */
@IntegrationTest
class CheckoutPromotionRacesIntegrationTest {

	static final Instant NOW = Instant.parse("2029-05-02T07:00:00Z");

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	InvoiceService invoices;

	@Autowired
	PaymentService payments;

	@Autowired
	CheckoutService checkout;

	@Autowired
	CheckoutDiscountService discounts;

	@Autowired
	CheckoutDiscountSource discountSource;

	@Autowired
	FakePaymentGateway fake;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	TestClock clock;

	PaymentFixtures fixtures;

	PromotionsFixtures promotions;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		CheckoutIntegrationTest.clearRateLimits(this.redis);
		this.fixtures = new PaymentFixtures(this.invoices, this.payments, this.fake, this.jdbc, this.port);
		this.promotions = new PromotionsFixtures(this.context);
	}

	@AfterEach
	void tearDown() {
		try {
			this.fixtures.deleteCreated();
		}
		finally {
			this.promotions.deleteCreated();
			this.clock.useSystemTime();
		}
	}

	// --- A start waiting at step 5 for a change that commits first ---

	@Test
	void aStartWhileTheHoldIsRemovedAnswersAmountChangedAndWritesNothing() throws Exception {
		UUID payer = this.promotions.newPayer();
		InvoiceView invoice = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");
		UUID discount = holdOn(invoice, payer, activeCode());

		Object outcome = startWhile(invoice, payer, "key-race-remove-00001", "1125.00",
				() -> this.discounts.remove(invoice.id(), discount, payer));

		assertAmountChanged(outcome);
		assertThat(this.promotions.statusOf("invoice_discounts", discount)).isEqualTo("RELEASED");
		assertNothingCommitted(invoice);
	}

	@Test
	void aStartWhileTheInvoiceIsCreditedAnswersAmountChangedAndWritesNothing() throws Exception {
		UUID payer = this.promotions.newPayer();
		InvoiceView invoice = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");
		UUID discount = holdOn(invoice, payer, activeCode());

		// A goodwill credit note of 100 after the start counted 1250 less the 125 held.
		Object outcome = startWhile(invoice, payer, "key-race-credit-00001", "1125.00",
				() -> this.invoices.issueCreditNote(invoice.id(), CreditNoteReason.GOODWILL, etb("100.00"),
						Actor.system("test-billing"), "test"));

		assertAmountChanged(outcome);
		assertThat(this.promotions.statusOf("invoice_discounts", discount)).isEqualTo("HELD");
		assertThat(inEthiopia(() -> this.invoices.creditNotes(invoice.id()))).singleElement()
			.satisfies(note -> assertThat(note.reason()).isEqualTo(CreditNoteReason.GOODWILL));
		assertThat(this.fixtures.invoiceNow(invoice.id()).balance()).isEqualTo(etb("1150.00"));
	}

	@Test
	void aStartWhileThePayersFirstBookingIsPaidAnswersAmountChangedAndWritesNothing() throws Exception {
		UUID payer = this.promotions.newPayer();
		String code = PromotionsFixtures.uniqueCode("FIRSTRACE");
		this.promotions.active(PromotionsFixtures.code(code, 10, 1, true, List.of(), NOW.plus(Duration.ofDays(30))));
		InvoiceView invoice = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");
		InvoiceView other = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");
		UUID discount = holdOn(invoice, payer, code);

		// Another invoice of the payer is paid after the start counted the first-booking hold.
		Object outcome = startWhile(invoice, payer, "key-race-first-000001", "1125.00",
				() -> this.invoices.allocatePayment(new PaymentToAllocate(UuidV7.next(), other.balance(),
						List.of(new PaymentToAllocate.Share(other.id(), other.balance()))), Actor.system("test-gateway"),
						"test"));

		assertAmountChanged(outcome);
		assertThat(this.promotions.statusOf("invoice_discounts", discount)).isEqualTo("HELD");
		assertNothingCommitted(invoice);
		// And the checkout no longer counts it.
		assertThat(inEthiopia(() -> this.checkout.checkout(invoice.id(), payer)).amountToPay())
			.isEqualTo(etb("1250.00"));
	}

	// --- A remove waiting while the hold is committed ---

	@Test
	void aRemoveWhileTheHoldIsCommittedAnswersThatItIsApplied() throws Exception {
		UUID payer = this.promotions.newPayer();
		InvoiceView invoice = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");
		UUID discount = holdOn(invoice, payer, activeCode());
		InvoiceView counted = this.fixtures.invoiceNow(invoice.id());
		CheckoutDiscountSource.HeldDiscounts held = inEthiopia(() -> this.discountSource.heldDiscounts(counted));

		// The remove has read the hold, and waits for the payer's credit account while the hold is
		// committed, as an attempt start commits it.
		Object outcome = whileWaiting(payer, () -> inEthiopia(() -> this.discounts.remove(invoice.id(), discount, payer)),
				() -> this.discountSource.commitHeld(counted, held,
						(reason, amount) -> this.invoices.issueCreditNote(invoice.id(), reason, amount,
								Actor.system("test-billing"), "test")));

		assertThat(outcome).isInstanceOf(PromotionStateConflictException.class);
		assertThat(this.promotions.statusOf("invoice_discounts", discount)).isEqualTo("APPLIED");
		assertThat(inEthiopia(() -> this.invoices.creditNotes(invoice.id()))).singleElement()
			.satisfies(note -> assertThat(note.reason()).isEqualTo(CreditNoteReason.PROMOTION_CODE));
	}

	// --- An earlier attempt to verify first ---

	@Test
	void aStartThatMustVerifyAnEarlierAttemptFirstCommitsNothingOfTheDiscounts() {
		UUID payer = this.promotions.newPayer();
		String code = activeCode();
		InvoiceView invoice = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");
		AttemptProgressView first = start(invoice, payer, "key-verify-first-0001", "1250.00", false);
		UUID oldIntent = intentOfAttempt(first.attempt().id());
		holdNextToPendingAttempt(invoice, payer, code, first.attempt().id());
		assertThat(inEthiopia(() -> this.checkout.checkout(invoice.id(), payer)).amountToPay()).isEqualTo(etb("1125.00"));

		// Unacknowledged: the warning, nothing committed.
		assertThatThrownBy(() -> start(invoice, payer, "key-verify-first-0002", "1125.00", false))
			.isInstanceOf(EarlierPaymentAwaitingException.class);
		// Acknowledged, but the earlier attempt's verify gets no answer: the start stops at
		// VerifyFirst, after which nothing of the discounts may have been written.
		this.fake.failNextVerify(new GatewayException("timeout", false, "timeout"));
		assertThatThrownBy(() -> start(invoice, payer, "key-verify-first-0002", "1125.00", true))
			.isInstanceOf(PaymentGatewayUnavailableException.class);
		assertThat(this.promotions.discountStatuses(invoice.id())).containsExactly("HELD");
		assertThat(inEthiopia(() -> this.invoices.creditNotes(invoice.id()))).isEmpty();
		assertThat(this.fixtures.invoiceNow(invoice.id()).credited()).isEqualTo(etb("0.00"));

		// Acknowledged and verified (still pending): the discount is committed, the old intent
		// cancelled, and a new one raised at 1125.
		AttemptProgressView second = start(invoice, payer, "key-verify-first-0002", "1125.00", true);
		assertThat(second.attempt().amount()).isEqualTo(etb("1125.00"));
		assertThat(this.promotions.discountStatuses(invoice.id())).containsExactly("APPLIED");
		assertThat(inEthiopia(() -> this.payments.get(oldIntent)).status()).isEqualTo(PaymentIntentStatus.CANCELLED);
		assertThat(intentOfAttempt(second.attempt().id())).isNotEqualTo(oldIntent);
		assertThat(this.fixtures.invoiceNow(invoice.id()).balance()).isEqualTo(etb("1125.00"));
		// The same key again: the same attempt, no second credit note.
		AttemptProgressView replay = start(invoice, payer, "key-verify-first-0002", "1125.00", true);
		assertThat(replay.attempt().id()).isEqualTo(second.attempt().id());
		assertThat(inEthiopia(() -> this.invoices.creditNotes(invoice.id()))).hasSize(1);
	}

	@Test
	void aStartWhoseEarlierAttemptTurnsOutPaidCommitsNoDiscount() {
		UUID payer = this.promotions.newPayer();
		String code = activeCode();
		InvoiceView invoice = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");
		AttemptProgressView first = start(invoice, payer, "key-verify-paid-00001", "1250.00", false);
		UUID discount = holdNextToPendingAttempt(invoice, payer, code, first.attempt().id());
		this.fake.complete(first.attempt().id());

		assertThatThrownBy(() -> start(invoice, payer, "key-verify-paid-00002", "1125.00", true))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class,
					conflict -> assertThat(conflict.kind()).isEqualTo(PaymentCheckoutConflictException.Kind.STATE_CONFLICT));
		this.fixtures.awaitQuiet();
		InvoiceView paid = this.fixtures.invoiceNow(invoice.id());
		assertThat(paid.status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(paid.paid()).isEqualTo(etb("1250.00"));
		assertThat(inEthiopia(() -> this.invoices.creditNotes(invoice.id()))).isEmpty();
		org.awaitility.Awaitility.await()
			.atMost(Duration.ofSeconds(30))
			.until(() -> this.promotions.statusOf("invoice_discounts", discount).equals("RELEASED"));
	}

	// --- A hold while an attempt is under way ---

	@Test
	void aCodeIsRefusedWhileAnAttemptIsUnderWay() {
		UUID payer = this.promotions.newPayer();
		String code = activeCode();
		InvoiceView invoice = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");
		start(invoice, payer, "key-locked-000000001", "1250.00", false);

		assertThatThrownBy(() -> this.promotions.apply(invoice, payer, code))
			.isInstanceOf(PromotionCheckoutLockedException.class);
		assertThat(this.promotions.discountStatuses(invoice.id())).isEmpty();
		assertThat(this.promotions.panel(invoice, payer).canApplyCode()).isFalse();
	}

	// --- Unordered: a start and a remove at the same moment ---

	/**
	 * A start and the customer's remove of the same hold, released together: one of them wins,
	 * never both, neither deadlocks, and the start never answers anything but its own outcome.
	 */
	@Test
	void anAttemptStartRacingARemoveNeverDeadlocksAndNeverHalfCommits() throws Exception {
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			for (int round = 0; round < 6; round++) {
				UUID payer = this.promotions.newPayer();
				InvoiceView invoice = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");
				UUID discount = holdOn(invoice, payer, activeCode());
				CountDownLatch go = new CountDownLatch(1);
				String key = "key-race-" + round + "-0000000000";
				Future<String> starting = pool.submit(() -> {
					go.await();
					try {
						start(invoice, payer, key, "1125.00", false);
						return "started";
					}
					catch (PaymentCheckoutConflictException conflict) {
						return conflict.kind().name();
					}
					catch (RuntimeException ex) {
						return ex.getClass().getName() + ": " + ex.getMessage();
					}
				});
				Future<String> removing = pool.submit(() -> {
					go.await();
					try {
						inEthiopia(() -> this.discounts.remove(invoice.id(), discount, payer));
						return "removed";
					}
					catch (PromotionCheckoutLockedException | PromotionStateConflictException refused) {
						return refused.getClass().getSimpleName();
					}
					catch (RuntimeException ex) {
						return ex.getClass().getName() + ": " + ex.getMessage();
					}
				});
				go.countDown();
				String started = starting.get(60, TimeUnit.SECONDS);
				String removed = removing.get(60, TimeUnit.SECONDS);
				String status = this.promotions.statusOf("invoice_discounts", discount);
				int notes = inEthiopia(() -> this.invoices.creditNotes(invoice.id())).size();
				String outcome = List.of(started, removed, status, Integer.toString(notes)).toString();

				assertThat(started).as(outcome).isIn("started", PaymentCheckoutConflictException.Kind.AMOUNT_CHANGED.name());
				assertThat(removed).as(outcome)
					.isIn("removed", "PromotionCheckoutLockedException", "PromotionStateConflictException");
				assertThat(started.equals("started") && removed.equals("removed")).as(outcome).isFalse();
				if (started.equals("started")) {
					assertThat(status).as(outcome).isEqualTo("APPLIED");
					assertThat(notes).as(outcome).isEqualTo(1);
				}
				else {
					assertThat(removed).as(outcome).isEqualTo("removed");
					assertThat(status).as(outcome).isEqualTo("RELEASED");
					assertThat(notes).as(outcome).isZero();
				}
			}
		}
		finally {
			pool.shutdownNow();
		}
	}

	// --- Helpers ---

	/**
	 * Runs the start on another thread while this test holds the payer's credit account: once the
	 * start waits for it (LOCK ORDER step 3 of the commit), the change is made in the holding
	 * transaction, which then commits and lets the start go on.
	 * @return the start's answer, or the exception it got
	 */
	private Object startWhile(InvoiceView invoice, UUID payer, String key, String amount, Runnable change)
			throws Exception {
		return whileWaiting(payer, () -> start(invoice, payer, key, amount, false), change);
	}

	/**
	 * Runs {@code waiting} on another thread while this test holds the payer's credit account, and
	 * once it waits for that lock, makes the change in the holding transaction and commits.
	 * @return what {@code waiting} answered, or the exception it got
	 */
	private Object whileWaiting(UUID payer, Supplier<Object> waiting, Runnable change)
			throws Exception {
		ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			Future<Object> answer = inEthiopia(() -> new TransactionTemplate(this.transactionManager).execute(status -> {
				this.jdbc.sql("""
						select id from service_credit_accounts
						where market_id = :market and customer_id = :payer
						for update
						""").param("market", MarketScope.require()).param("payer", payer).query(UUID.class).single();
				Future<Object> waited = pool.submit(() -> {
					try {
						return waiting.get();
					}
					catch (RuntimeException ex) {
						return ex;
					}
				});
				awaitWaitingForTheCreditAccount(waited);
				change.run();
				return waited;
			}));
			return answer.get(60, TimeUnit.SECONDS);
		}
		finally {
			pool.shutdownNow();
		}
	}

	/** Until a transaction waits for a credit account's row lock; fails if {@code waiting} ends first. */
	private void awaitWaitingForTheCreditAccount(Future<Object> waiting) {
		long until = System.nanoTime() + Duration.ofSeconds(30).toNanos();
		while (waitingForACreditAccount() == 0) {
			if (waiting.isDone()) {
				throw new AssertionError("It ended without waiting for the payer's credit account: " + outcomeOf(waiting));
			}
			if (System.nanoTime() - until > 0) {
				this.jdbc.sql("select pg_stat_clear_snapshot()").query((row, number) -> 1).list();
				throw new AssertionError("Nothing waited for the payer's credit account; active: " + this.jdbc
					.sql("select state || ' ' || coalesce(wait_event_type, '-') || ' ' || left(query, 200) from pg_stat_activity where datname = current_database() and state <> 'idle'")
					.query(String.class)
					.list());
			}
			try {
				Thread.sleep(20);
			}
			catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				throw new AssertionError(interrupted);
			}
		}
	}

	private long waitingForACreditAccount() {
		// The statistics views are a snapshot per transaction, and this runs in the holding one.
		this.jdbc.sql("select pg_stat_clear_snapshot()").query((row, number) -> 1).list();
		return this.jdbc.sql("""
				select count(*) from pg_stat_activity
				where datname = current_database() and wait_event_type = 'Lock'
				  and query ilike '%service_credit_accounts%for update%'
				""").query(Long.class).single();
	}

	private static Object outcomeOf(Future<Object> done) {
		try {
			return done.get();
		}
		catch (Exception ex) {
			return ex;
		}
	}

	private static void assertAmountChanged(Object outcome) {
		assertThat(outcome).isInstanceOfSatisfying(PaymentCheckoutConflictException.class,
				conflict -> assertThat(conflict.kind()).isEqualTo(PaymentCheckoutConflictException.Kind.AMOUNT_CHANGED));
	}

	/** No credit note, nothing credited, and no attempt on the invoice. */
	private void assertNothingCommitted(InvoiceView invoice) {
		assertThat(inEthiopia(() -> this.invoices.creditNotes(invoice.id()))).isEmpty();
		assertThat(this.fixtures.invoiceNow(invoice.id()).credited()).isEqualTo(etb("0.00"));
		assertThat(this.jdbc.sql("""
				select count(*) from payment_attempts a join payment_intent_invoices i on i.intent_id = a.intent_id
				where i.invoice_id = :invoice
				""").param("invoice", invoice.id()).query(Long.class).single()).isZero();
	}

	private UUID holdOn(InvoiceView invoice, UUID payer, String code) {
		UUID discount = this.promotions.apply(invoice, payer, code).panel().discounts().getFirst().id();
		assertThat(inEthiopia(() -> this.checkout.checkout(invoice.id(), payer)).amountToPay()).isEqualTo(etb("1125.00"));
		return discount;
	}

	/**
	 * A hold next to a pending attempt, as the contract's best-effort check allows when the hold
	 * and the start cross: the attempt is marked FAILED for the hold and PENDING again after it.
	 */
	private UUID holdNextToPendingAttempt(InvoiceView invoice, UUID payer, String code, UUID attemptId) {
		this.jdbc.sql("UPDATE payment_attempts SET status = 'FAILED' WHERE id = :id").param("id", attemptId).update();
		UUID discount = this.promotions.apply(invoice, payer, code).panel().discounts().getFirst().id();
		this.jdbc.sql("UPDATE payment_attempts SET status = 'PENDING' WHERE id = :id").param("id", attemptId).update();
		return discount;
	}

	private String activeCode() {
		String code = PromotionsFixtures.uniqueCode("RACE");
		this.promotions.active(PromotionsFixtures.code(code, 100, 5, NOW.plus(Duration.ofDays(30))));
		return code;
	}

	private AttemptProgressView start(InvoiceView invoice, UUID payer, String key, String amount, boolean ack) {
		return inEthiopia(() -> this.checkout.startAttempt(invoice.id(), payer, key,
				new PaymentAttemptRequest(CARD, Money.of(amount, "ETB"), null, ack)));
	}

	private UUID intentOfAttempt(UUID attemptId) {
		return this.jdbc.sql("SELECT intent_id FROM payment_attempts WHERE id = :attempt")
			.param("attempt", attemptId)
			.query(UUID.class)
			.single();
	}

}
