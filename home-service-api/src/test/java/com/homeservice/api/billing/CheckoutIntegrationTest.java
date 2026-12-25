package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.PaymentFixtures.CARD;
import static com.homeservice.api.billing.PaymentFixtures.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.payment.gateway.GatewayException;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * The signed-in payer's checkout against the real database and the fake gateway (Plan P1.D1, "a retry
 * after a failed attempt charges once"; contract billing.yaml, "CHECKOUT STATE" and "RETRY, CHANGE OF
 * METHOD AND NO DUPLICATE CHARGES"). Every amount is illustrative (Design §5.2).
 */
@IntegrationTest
class CheckoutIntegrationTest {

	static final Instant NOW = Instant.parse("2029-05-02T07:00:00Z");

	/** Obviously fake numbers of the +251 range (AGENTS.md section 7). */
	static final String PHONE = "+251900000301";

	static final String OTHER_PHONE = "+251900000302";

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

	@Autowired
	PlatformTransactionManager transactionManager;

	BillingFixtures billing;

	PaymentFixtures fixtures;

	@Nullable AgreementView order;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		clearRateLimits(this.redis);
		this.billing = new BillingFixtures(this.agreements, this.jdbc);
		this.fixtures = new PaymentFixtures(this.invoices, this.payments, this.fake, this.jdbc, this.port);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.billing.deleteCreated();
		this.clock.useSystemTime();
	}

	@Test
	void aRetryAfterAFailedAttemptChargesOnce() {
		InvoiceView invoice = invoice("1250.00");
		AttemptProgressView first = start(invoice, "key-0000000000000001", CARD, "1250.00", null, false);
		assertThat(first.attempt().status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(first.attempt().checkoutUrl()).isNotNull();
		this.fake.fail(first.attempt().id());
		verify(first.attempt().id());

		// The same request again (a client retry): the original attempt as it is now, no new charge.
		AttemptProgressView replay = start(invoice, "key-0000000000000001", CARD, "1250.00", null, false);
		assertThat(replay.attempt().id()).isEqualTo(first.attempt().id());
		assertThat(replay.attempt().status()).isEqualTo(PaymentAttemptStatus.FAILED);
		assertThat(replay.attempt().failureReason()).isEqualTo(PaymentFailureReason.DECLINED);
		assertThat(replay.checkoutState()).isEqualTo(CheckoutState.PAYABLE);
		assertThat(this.fake.payment(first.attempt().id()).orElseThrow().creationRequests()).isEqualTo(1);

		// "Try again": a new key starts one new attempt, without a warning (the failed one is final).
		AttemptProgressView second = start(invoice, "key-0000000000000002", CARD, "1250.00", null, false);
		assertThat(second.attempt().id()).isNotEqualTo(first.attempt().id());
		this.fake.complete(second.attempt().id());
		verify(second.attempt().id());
		this.fixtures.awaitQuiet();

		assertThat(this.fixtures.invoiceNow(invoice.id()).status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(statusesOf(invoice)).containsExactlyInAnyOrder(PaymentAttemptStatus.FAILED,
				PaymentAttemptStatus.SUCCEEDED);
		assertThatThrownBy(() -> start(invoice, "key-0000000000000003", CARD, "1250.00", null, true))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class,
					conflict -> assertThat(conflict.kind()).isEqualTo(PaymentCheckoutConflictException.Kind.STATE_CONFLICT));
		assertThat(statusesOf(invoice)).hasSize(2);
		assertThat(inEthiopia(() -> this.checkout.checkout(invoice.id(), PAYER)).state()).isEqualTo(CheckoutState.PAID);
	}

	@Test
	void aRetryAfterAnUnknownGatewayAnswerAsksTheGatewayAgainWithTheSameIdempotencyKey() {
		InvoiceView invoice = invoice("1250.00");
		this.fake.loseNextCreationAnswer(new GatewayException("timeout", false, "timeout"));

		assertThatThrownBy(() -> start(invoice, "key-0000000000000011", CARD, "1250.00", null, false))
			.isInstanceOf(PaymentGatewayUnavailableException.class);
		AttemptProgressView retried = start(invoice, "key-0000000000000011", CARD, "1250.00", null, false);

		assertThat(retried.attempt().status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(statusesOf(invoice)).hasSize(1);
		// The gateway was asked twice for the same payment (same reference and gateway key): one charge.
		assertThat(this.fake.payment(retried.attempt().id()).orElseThrow().creationRequests()).isEqualTo(2);
	}

	@Test
	void theIdempotencyKeyResolvesToTheOriginalAttemptAfterItsIntentWasReplaced() {
		InvoiceView invoice = invoice("1250.00");
		AttemptProgressView first = start(invoice, "key-0000000000000021", CARD, "1250.00", null, false);
		UUID firstIntent = this.fixtures.attemptNow(first.attempt().id()).intentId();
		// The invoice now owes less: the open intent no longer matches it.
		inEthiopia(() -> this.invoices.issueCreditNote(invoice.id(), CreditNoteReason.GOODWILL,
				Money.of("250.00", "ETB"), STAFF, "admin-console"));

		AttemptProgressView replay = start(invoice, "key-0000000000000021", CARD, "1250.00", null, false);
		assertThat(replay.attempt().id()).isEqualTo(first.attempt().id());
		assertThat(statusesOf(invoice)).hasSize(1);

		assertThatThrownBy(() -> start(invoice, "key-0000000000000022", CARD, "1250.00", null, true))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class,
					conflict -> assertThat(conflict.kind()).isEqualTo(PaymentCheckoutConflictException.Kind.AMOUNT_CHANGED));
		AttemptProgressView second = start(invoice, "key-0000000000000022", CARD, "1000.00", null, true);

		UUID secondIntent = this.fixtures.attemptNow(second.attempt().id()).intentId();
		assertThat(secondIntent).isNotEqualTo(firstIntent);
		assertThat(this.fixtures.intentNow(firstIntent).status()).isEqualTo(PaymentIntentStatus.CANCELLED);
		assertThat(this.fixtures.intentNow(secondIntent).amount()).isEqualTo(Money.of("1000.00", "ETB"));
		// The earlier attempt can still succeed, so the checkout keeps showing it.
		CheckoutView view = inEthiopia(() -> this.checkout.checkout(invoice.id(), PAYER));
		assertThat(view.state()).isEqualTo(CheckoutState.IN_PROGRESS);
		assertThat(view.attempts()).extracting(CheckoutAttemptView::id)
			.containsExactly(second.attempt().id(), first.attempt().id());
		assertThat(view.amountToPay()).isEqualTo(Money.of("1000.00", "ETB"));
	}

	@Test
	void aChangeOfMethodWarnsFirstAndVerifiesTheEarlierAttemptAfresh() {
		InvoiceView invoice = invoice("1250.00");
		AttemptProgressView wallet = start(invoice, "key-0000000000000031", WALLET, "1250.00", PHONE, false);
		assertThat(wallet.attempt().phoneNumberMasked()).isEqualTo("+**********01");
		assertThat(wallet.attempt().customerActionExpiresAt()).isEqualTo(NOW.plusSeconds(180));
		assertThat(wallet.attempt().checkoutUrl()).isNull();

		assertThatThrownBy(() -> start(invoice, "key-0000000000000032", CARD, "1250.00", null, false))
			.isInstanceOfSatisfying(EarlierPaymentAwaitingException.class,
					warning -> assertThat(warning.earlierAttempts()).containsExactly(
							new EarlierPaymentAwaitingException.EarlierAttempt(WALLET, PaymentAttemptChannel.SIGNED_IN)));
		assertThat(statusesOf(invoice)).hasSize(1);

		// The fresh verify gets no answer: the earlier request might still be paid.
		this.fake.failNextVerify(new GatewayException("timeout", false, "timeout"));
		assertThatThrownBy(() -> start(invoice, "key-0000000000000032", CARD, "1250.00", null, true))
			.isInstanceOf(PaymentGatewayUnavailableException.class);
		assertThat(statusesOf(invoice)).hasSize(1);

		AttemptProgressView card = start(invoice, "key-0000000000000032", CARD, "1250.00", null, true);
		assertThat(card.attempt().id()).isNotEqualTo(wallet.attempt().id());
		assertThat(statusesOf(invoice)).containsExactly(PaymentAttemptStatus.PENDING, PaymentAttemptStatus.PENDING);
	}

	@Test
	void anAcknowledgedStartIsRefusedWhenTheFreshVerifyShowsTheEarlierAttemptPaid() {
		InvoiceView invoice = invoice("1250.00");
		AttemptProgressView first = start(invoice, "key-0000000000000041", CARD, "1250.00", null, false);
		// Paid at the gateway, and nothing has told the API yet (no webhook, no poll).
		this.fake.complete(first.attempt().id());

		assertThatThrownBy(() -> start(invoice, "key-0000000000000042", WALLET, "1250.00", PHONE, true))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class,
					conflict -> assertThat(conflict.kind()).isEqualTo(PaymentCheckoutConflictException.Kind.STATE_CONFLICT));
		this.fixtures.awaitQuiet();

		assertThat(statusesOf(invoice)).containsExactly(PaymentAttemptStatus.SUCCEEDED);
		assertThat(this.fixtures.invoiceNow(invoice.id()).status()).isEqualTo(InvoiceStatus.PAID);
	}

	@Test
	void aStartChecksTheIdempotencyKeyTheAmountTheMethodAndThePhoneNumber() {
		InvoiceView invoice = invoice("1250.00");

		assertThatThrownBy(() -> start(invoice, "key-0000000000000051", CARD, "1300.00", null, false))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class,
					conflict -> assertThat(conflict.kind()).isEqualTo(PaymentCheckoutConflictException.Kind.AMOUNT_CHANGED));
		assertThat(invalid(invoice, "example-unknown-method", null)).isEqualTo("method_not_available");
		assertThat(invalid(invoice, WALLET, null)).isEqualTo("phone_number_required");
		assertThat(invalid(invoice, CARD, PHONE)).isEqualTo("phone_number_invalid");
		assertThat(invalid(invoice, WALLET, "+256700000001")).isEqualTo("phone_number_invalid");
		assertThat(invalid(invoice, WALLET, "not a number")).isEqualTo("phone_number_invalid");
		assertThat(statusesOf(invoice)).isEmpty();

		start(invoice, "key-0000000000000052", CARD, "1250.00", null, false);
		// The same key with another body.
		assertThatThrownBy(() -> start(invoice, "key-0000000000000052", WALLET, "1250.00", PHONE, true))
			.isInstanceOf(PaymentIdempotencyKeyReusedException.class);
		assertThat(statusesOf(invoice)).hasSize(1);
	}

	/**
	 * An Idempotency-Key is bound to its whole request: the same key with another invoice, method,
	 * amount or phone number is refused (422), and each case differs from the first request in that
	 * one field only, so it fails if the field is left out of the fingerprint. The acknowledgement is
	 * not part of it: the client adds it when it resends the same request after the warning.
	 */
	@ParameterizedTest(name = "another {0}")
	@ValueSource(strings = { "invoice", "method", "amount", "phone number" })
	void theIdempotencyKeyIsBoundToEachFieldOfTheRequest(String changed) {
		InvoiceView invoice = invoice("1250.00");
		InvoiceView other = invoice("1250.00");
		String key = "key-0000000000000061";
		AttemptProgressView first = start(invoice, key, WALLET, "1250.00", PHONE, false);

		InvoiceView target = changed.equals("invoice") ? other : invoice;
		String method = changed.equals("method") ? CARD : WALLET;
		String amount = changed.equals("amount") ? "1300.00" : "1250.00";
		String phone = changed.equals("phone number") ? OTHER_PHONE : PHONE;
		assertThatThrownBy(() -> start(target, key, method, amount, phone, false))
			.isInstanceOf(PaymentIdempotencyKeyReusedException.class);

		assertThat(start(invoice, key, WALLET, "1250.00", PHONE, true).attempt().id()).isEqualTo(first.attempt().id());
		assertThat(statusesOf(invoice)).hasSize(1);
		assertThat(statusesOf(other)).isEmpty();
	}

	@Test
	void aPhoneNumberReceivesAtMostTheConfiguredPromptsPerHour() {
		InvoiceView invoice = invoice("1250.00");
		for (int i = 0; i < 5; i++) {
			start(invoice, "key-00000000000006" + i + "0", WALLET, "1250.00", PHONE, i > 0);
		}

		assertThatThrownBy(() -> start(invoice, "key-0000000000000699", WALLET, "1250.00", PHONE, true))
			.isInstanceOfSatisfying(PaymentRequestsThrottledException.class,
					throttled -> assertThat(throttled.retryAfter()).isEqualTo(Duration.ofHours(1)));
		// Another number is not limited by this one.
		start(invoice, "key-0000000000000698", WALLET, "1250.00", OTHER_PHONE, true);
		assertThat(statusesOf(invoice)).hasSize(6);
	}

	@Test
	void anIntentHasAtMostTheConfiguredAttempts() {
		InvoiceView invoice = invoice("1250.00");
		for (int i = 0; i < 10; i++) {
			start(invoice, "key-0000000000000" + (700 + i), CARD, "1250.00", null, i > 0);
		}

		assertThatThrownBy(() -> start(invoice, "key-0000000000000799", CARD, "1250.00", null, true))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class, conflict -> assertThat(conflict.kind())
				.isEqualTo(PaymentCheckoutConflictException.Kind.ATTEMPTS_EXHAUSTED));
		assertThat(statusesOf(invoice)).hasSize(10);
	}

	@Test
	void theCheckoutShowsWhatIsOwedTheMethodsForItAndThePaymentInProgress() {
		InvoiceView invoice = invoice("1250.00");

		CheckoutView payable = inEthiopia(() -> this.checkout.checkout(invoice.id(), PAYER));
		assertThat(payable.state()).isEqualTo(CheckoutState.PAYABLE);
		assertThat(payable.marketCode()).isEqualTo("ET");
		assertThat(payable.amountToPay()).isEqualTo(Money.of("1250.00", "ETB"));
		assertThat(payable.intent()).isNull();
		assertThat(payable.attempts()).isEmpty();
		assertThat(payable.methods()).extracting(PaymentMethodView::code).containsExactly(WALLET, CARD);
		assertThat(payable.pollAfter()).isNull();

		AttemptProgressView started = start(invoice, "key-0000000000000081", WALLET, "1250.00", PHONE, false);
		assertThat(started.checkoutState()).isEqualTo(CheckoutState.IN_PROGRESS);
		assertThat(started.pollAfter()).isEqualTo(Duration.ofSeconds(5));
		CheckoutView inProgress = inEthiopia(() -> this.checkout.checkout(invoice.id(), PAYER));
		assertThat(inProgress.state()).isEqualTo(CheckoutState.IN_PROGRESS);
		assertThat(inProgress.intent()).isNotNull();
		assertThat(inProgress.attempts()).singleElement()
			.satisfies(attempt -> assertThat(attempt.phoneNumberMasked()).isEqualTo("+**********01"));
		assertThat(inProgress.methods()).isNotEmpty();
		assertThat(inProgress.pollAfter()).isEqualTo(Duration.ofSeconds(5));

		// Above the wallet's maximum (illustrative), only the card is offered.
		InvoiceView large = invoice("150000.00");
		assertThat(inEthiopia(() -> this.checkout.checkout(large.id(), PAYER)).methods())
			.extracting(PaymentMethodView::code)
			.containsExactly(CARD);
		assertThat(invalid(large, WALLET, PHONE)).isEqualTo("method_not_available");

		// Another customer's invoice is not found.
		assertThatThrownBy(() -> inEthiopia(() -> this.checkout.checkout(invoice.id(), BillingFixtures.OTHER_PAYER)))
			.isInstanceOf(InvoiceNotFoundException.class);
		assertThatThrownBy(
				() -> inEthiopia(() -> this.checkout.attempt(started.attempt().id(), BillingFixtures.OTHER_PAYER)))
			.isInstanceOf(PaymentAttemptNotFoundException.class);
	}

	@Test
	void anInvoiceInACombinedPaymentOrCreditedInFullIsNotPayable() {
		InvoiceView combined = invoice("1250.00");
		InvoiceView other = invoice("500.00");
		this.fixtures.intent(combined.id(), other.id());
		CheckoutView view = inEthiopia(() -> this.checkout.checkout(combined.id(), PAYER));
		assertThat(view.state()).isEqualTo(CheckoutState.NOT_PAYABLE);
		assertThat(view.notPayableReason()).isEqualTo(NotPayableReason.IN_COMBINED_PAYMENT);
		assertThat(view.intent()).isNull();
		assertThatThrownBy(() -> start(combined, "key-0000000000000091", CARD, "1250.00", null, false))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class,
					conflict -> assertThat(conflict.kind()).isEqualTo(PaymentCheckoutConflictException.Kind.STATE_CONFLICT));

		InvoiceView credited = invoice("300.00");
		inEthiopia(() -> this.invoices.issueCreditNote(credited.id(), CreditNoteReason.GOODWILL,
				Money.of("300.00", "ETB"), STAFF, "admin-console"));
		CheckoutView nothingOwed = inEthiopia(() -> this.checkout.checkout(credited.id(), PAYER));
		assertThat(nothingOwed.state()).isEqualTo(CheckoutState.NOT_PAYABLE);
		assertThat(nothingOwed.notPayableReason()).isEqualTo(NotPayableReason.INVOICE_CLOSED);
		assertThat(nothingOwed.methods()).isEmpty();
		assertThat(nothingOwed.amountToPay()).isNull();
	}

	@Test
	void anAttemptTheGatewayNeverHeardOfEndsOnItsLastVerifyAfterTheGracePeriod() {
		InvoiceView invoice = invoice("1250.00");
		// The start never reached the gateway, and its answer is unknown.
		this.fake.failNextCreation(new GatewayException("timeout", false, "timeout"));
		assertThatThrownBy(() -> start(invoice, "key-0000000000000101", WALLET, "1250.00", PHONE, false))
			.isInstanceOf(PaymentGatewayUnavailableException.class);
		UUID attemptId = this.jdbc
			.sql("SELECT a.id FROM payment_attempts a JOIN payment_intent_invoices s ON s.intent_id = a.intent_id "
					+ "WHERE s.invoice_id = :invoice")
			.param("invoice", invoice.id())
			.query(UUID.class)
			.single();
		Instant due = NOW.plusSeconds(180).plus(Duration.ofMinutes(30));
		assertThat(this.jdbc.sql("SELECT due_at FROM shared_timer WHERE target_id = :id AND action = :action")
			.param("id", attemptId)
			.param("action", PaymentService.FINAL_VERIFY_ACTION)
			.query(java.sql.Timestamp.class)
			.single()
			.toInstant()).isEqualTo(due);
		assertThat(inEthiopia(() -> this.checkout.checkout(invoice.id(), PAYER)).state())
			.isEqualTo(CheckoutState.IN_PROGRESS);

		// Before the grace has passed, and on a try that is not the last, nothing changes.
		this.clock.fixAt(due.minusSeconds(1));
		inEthiopia(() -> this.payments.verify(attemptId, true));
		this.clock.fixAt(due);
		inEthiopia(() -> this.payments.verify(attemptId, false));
		assertThat(this.fixtures.attemptNow(attemptId).status()).isEqualTo(PaymentAttemptStatus.CREATED);

		inEthiopia(() -> this.payments.verify(attemptId, true));

		assertThat(this.fixtures.attemptNow(attemptId).status()).isEqualTo(PaymentAttemptStatus.EXPIRED);
		assertThat(inEthiopia(() -> this.checkout.checkout(invoice.id(), PAYER)).state())
			.isEqualTo(CheckoutState.PAYABLE);
	}

	@Test
	void theFinalVerifyTimerAsksForAVerifyCallOfAnAttemptThatIsNotFinal() {
		InvoiceView invoice = invoice("1250.00");
		AttemptProgressView started = start(invoice, "key-0000000000000111", CARD, "1250.00", null, false);
		this.fake.complete(started.attempt().id());

		inEthiopia(() -> new TransactionTemplate(this.transactionManager)
			.executeWithoutResult(status -> this.payments.finalVerificationDue(started.attempt().id())));
		this.fixtures.awaitQuiet();

		assertThat(this.fixtures.attemptNow(started.attempt().id()).status()).isEqualTo(PaymentAttemptStatus.SUCCEEDED);
	}

	/** Deletes the checkout's request counters, so each test starts with its full limits. */
	static void clearRateLimits(StringRedisTemplate redis) {
		var keys = redis.keys("billing:checkout:*");
		if (keys != null && !keys.isEmpty()) {
			redis.delete(keys);
		}
	}

	private String invalid(InvoiceView invoice, String method, @Nullable String phone) {
		try {
			start(invoice, "key-" + UUID.randomUUID().toString().substring(0, 18), method,
					invoice.balance().amount().toPlainString(), phone, true);
		}
		catch (PaymentInvalidInputException invalid) {
			return invalid.error().code();
		}
		throw new AssertionError("Expected 422");
	}

	private InvoiceView invoice(String amount) {
		return this.fixtures.issuedInvoice(order(), amount);
	}

	private AgreementView order() {
		if (this.order == null) {
			this.order = this.billing.oneTimeOrder(LocalDate.of(2029, 5, 12), PAYER);
		}
		return this.order;
	}

	private AttemptProgressView start(InvoiceView invoice, String key, String method, String amount,
			@Nullable String phone, boolean acknowledged) {
		return inEthiopia(() -> this.checkout.startAttempt(invoice.id(), PAYER, key,
				new PaymentAttemptRequest(method, Money.of(amount, "ETB"), phone, acknowledged)));
	}

	private void verify(UUID attemptId) {
		inEthiopia(() -> this.payments.verify(attemptId));
	}

	/** The statuses of every attempt on the invoice's intents, oldest first. */
	private List<PaymentAttemptStatus> statusesOf(InvoiceView invoice) {
		return this.jdbc
			.sql("SELECT a.status FROM payment_attempts a JOIN payment_intent_invoices s ON s.intent_id = a.intent_id "
					+ "WHERE s.invoice_id = :invoice ORDER BY a.created_at, a.id")
			.param("invoice", invoice.id())
			.query(String.class)
			.list()
			.stream()
			.map(PaymentAttemptStatus::valueOf)
			.toList();
	}

}
