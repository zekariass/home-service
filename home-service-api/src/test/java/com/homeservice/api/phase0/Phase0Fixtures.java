package com.homeservice.api.phase0;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.billing.PaymentAttemptView;
import com.homeservice.api.billing.PaymentIntentView;
import com.homeservice.api.billing.PaymentRecords;
import com.homeservice.api.billing.PaymentService;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.ledger.AccountBalanceView;
import com.homeservice.api.ledger.EntrySide;
import com.homeservice.api.ledger.LedgerEntryView;
import com.homeservice.api.ledger.LedgerService;
import com.homeservice.api.ledger.LedgerTransactionView;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.HolidayRule;
import com.homeservice.api.scheduling.agreement.NewAgreement;
import com.homeservice.api.scheduling.agreement.ScheduleRule;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Shared test data for the Phase 0 exit-criteria tests (Plan §4, P0.29): the seeded Ethiopia
 * market, agreements made through the scheduling module's published API as the booking module
 * will make them (Plan P1.A1), fake-gateway webhooks posted to the real endpoint, waiting for the
 * asynchronous steps, and the clean-up of the rows a test made.
 * <p>
 * Nothing here writes another module's tables to set up a state: every state comes from a
 * published service or the real HTTP endpoint. The SQL is read-only lookups the published APIs do
 * not offer yet (noted where used), and the clean-up AGENTS.md section 6 asks for.
 * <p>
 * <b>Every price, rate and amount here is illustrative</b> (Design §5.2), chosen to exercise the
 * rules. None of it is a business decision. Names, IDs and phone numbers are fake.
 */
final class Phase0Fixtures {

	/** The seeded Ethiopia market (markets module migrations). */
	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	/** The market's code, as the webhook URL names it. */
	static final String MARKET_CODE = "ET";

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	/** The payer of every agreement here (a fake ID). */
	static final UUID PAYER = UUID.fromString("01a2a257-0000-7000-8000-0000000f0029");

	static final Actor CUSTOMER = Actor.customer(PAYER.toString());

	static final Actor STAFF = Actor.staff("staff-phase0-operator");

	/** The maker of a configuration change (Design §9.2). */
	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-phase0-maker"), "admin-console");

	/** The second staff member, who approves it. */
	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("staff-phase0-checker"), "admin-console");

	/** An illustrative payment method the test configuration routes to the fake gateway. */
	static final String WALLET = "fake-wallet";

	/** Illustrative price of one cleaning visit. */
	static final Money VISIT_PRICE = Money.of("1414.50", "ETB");

	static final Duration TIMEOUT = Duration.ofSeconds(30);

	private final AgreementService agreements;

	private final PaymentService payments;

	private final FakePaymentGateway gateway;

	private final LedgerService ledger;

	private final JdbcClient jdbc;

	private final Clock clock;

	private final int port;

	private final List<UUID> agreementIds = new ArrayList<>();

	private final List<UUID> intentIds = new ArrayList<>();

	Phase0Fixtures(AgreementService agreements, PaymentService payments, FakePaymentGateway gateway,
			LedgerService ledger, JdbcClient jdbc, Clock clock, int port) {
		this.agreements = agreements;
		this.payments = payments;
		this.gateway = gateway;
		this.ledger = ledger;
		this.jdbc = jdbc;
		this.clock = clock;
		this.port = port;
	}

	static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

	static void inEthiopia(Runnable operation) {
		MarketScope.run(ETHIOPIA, operation);
	}

	// --- Agreements, as the booking module creates them on acceptance (Plan P1.A1) ---

	/** A one-time order of one 4-hour visit at 09:00 in Addis Ababa on {@code date}. */
	AgreementView oneTimeOrder(LocalDate date, Money price) {
		return accept(new NewAgreement(UuidV7.next(), 1, AgreementKind.ONE_TIME_ORDER, PAYER, PAYER, null,
				policyKey(), ADDIS_ABABA, new ScheduleRule.OneTime(date, LocalTime.of(9, 0), Duration.ofHours(4)),
				price, null));
	}

	/**
	 * A recurring plan of 4-hour visits on Monday, Wednesday and Friday at 09:00, from
	 * {@code startsOn} for {@code weeks} weeks, keeping visits on public holidays.
	 */
	AgreementView plan(LocalDate startsOn, int weeks, Money pricePerVisit) {
		return accept(new NewAgreement(UuidV7.next(), 1, AgreementKind.RECURRING_PLAN, PAYER, PAYER, null, policyKey(),
				ADDIS_ABABA,
				new ScheduleRule.Weekly(startsOn, startsOn.plusWeeks(weeks).minusDays(1),
						EnumSet.of(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), LocalTime.of(9, 0),
						Duration.ofHours(4), 1),
				pricePerVisit, HolidayRule.KEEP));
	}

	private AgreementView accept(NewAgreement agreement) {
		AgreementView created = inEthiopia(
				() -> this.agreements.createFromAcceptedOffer(agreement, CUSTOMER, "customer-app"));
		this.agreementIds.add(created.id());
		return created;
	}

	/** A key no published policy uses: neither billing nor payments need a policy. */
	private static String policyKey() {
		return "test-phase0-" + UuidV7.next();
	}

	// --- Payments ---

	/**
	 * The payer pays an invoice in full with the fake gateway, as in production: a payment intent
	 * for it, an attempt with the gateway, the customer completing the payment at the gateway, and
	 * the gateway's signed success webhook delivered once to the real endpoint. Returns the attempt
	 * once the asynchronous payment steps are done; its ID is the payment's.
	 */
	PaymentAttemptView payWithFakeGateway(UUID invoiceId) {
		PaymentIntentView intent = inEthiopia(
				() -> this.payments.createIntent(List.of(invoiceId), CUSTOMER, "customer-app"));
		trackIntent(intent.id());
		PaymentAttemptView attempt = inEthiopia(() -> this.payments.startAttempt(intent.id(), WALLET,
				"phase0-" + UuidV7.next(), CUSTOMER, "customer-app"));
		this.gateway.complete(attempt.id());
		String body = webhookBody("evt_phase0_" + UuidV7.next(), "payment.succeeded", attempt.id());
		int status = deliverWebhook(body, this.clock.instant());
		if (status != 204) {
			throw new AssertionError("The webhook endpoint answered " + status);
		}
		awaitQuiet();
		return inEthiopia(() -> this.payments.getAttempt(attempt.id()));
	}

	/** Remembers a payment intent for {@link #deleteCreated()}. */
	UUID trackIntent(UUID intentId) {
		this.intentIds.add(intentId);
		return intentId;
	}

	/** A webhook in the fake gateway's format about the attempt, as the gateway would send it. */
	String webhookBody(String eventId, String type, UUID attemptId) {
		return this.gateway.webhookBody(eventId, type, attemptId);
	}

	/**
	 * Posts a webhook body to the real webhook endpoint over HTTP, signed by the fake gateway at
	 * {@code signedAt} as a real gateway signs it, and returns the HTTP status.
	 */
	int deliverWebhook(String body, Instant signedAt) {
		FakePaymentGateway.SignedWebhook signed = this.gateway.webhook(MARKET_CODE, body, signedAt);
		return RestClient.create("http://localhost:" + this.port)
			.post()
			.uri("/api/v1/payments/webhooks/" + FakePaymentGateway.ID + "/" + MARKET_CODE)
			.contentType(MediaType.APPLICATION_JSON)
			.headers(headers -> signed.headers().forEach(headers::set))
			.body(signed.body().getBytes(StandardCharsets.UTF_8))
			.exchange((request, response) -> response.getStatusCode().value());
	}

	/**
	 * How many webhooks of the fake gateway the inbox stored with this event ID (0 or 1). Read
	 * directly: the inbox has no published read API.
	 */
	long storedWebhooks(String eventId) {
		return this.jdbc
			.sql("SELECT count(*) FROM shared_webhook_inbox WHERE source = :source AND external_event_id = :id")
			.param("source", FakePaymentGateway.ID)
			.param("id", eventId)
			.query(Long.class)
			.single();
	}

	/**
	 * The ledger transactions about a payment, read through the ledger's published API. Their IDs
	 * are looked up directly, because the ledger publishes no lookup by reference yet (follow-up).
	 */
	List<LedgerTransactionView> ledgerTransactionsOfPayment(UUID paymentId) {
		List<UUID> ids = this.jdbc
			.sql("SELECT id FROM ledger_transactions WHERE market_id = :market AND reference_type = :type "
					+ "AND reference_id = :id ORDER BY posted_at, id")
			.param("market", ETHIOPIA)
			.param("type", PaymentRecords.PAYMENT)
			.param("id", paymentId)
			.query(UUID.class)
			.list();
		return ids.stream().map(id -> inEthiopia(() -> this.ledger.getTransaction(id))).toList();
	}

	/**
	 * Waits until no fake-gateway webhook is waiting in the inbox and no event about the tracked
	 * payment intents or their attempts is still undelivered: the asynchronous payment steps (inbox
	 * handler, server-side verification, allocation) are done. Later steps (agreement activation)
	 * are awaited on their outcome.
	 */
	void awaitQuiet() {
		await().atMost(TIMEOUT).pollInterval(Duration.ofMillis(100)).until(() -> {
			long waiting = this.jdbc
				.sql("SELECT count(*) FROM shared_webhook_inbox WHERE source = :source AND status = 'RECEIVED'")
				.param("source", FakePaymentGateway.ID)
				.query(Long.class)
				.single();
			return waiting == 0 && incompletePublications() == 0;
		});
	}

	private long incompletePublications() {
		List<String> ids = new ArrayList<>();
		for (UUID intentId : this.intentIds) {
			ids.add(intentId.toString());
			this.jdbc.sql("SELECT id FROM payment_attempts WHERE intent_id = :intent")
				.param("intent", intentId)
				.query(UUID.class)
				.list()
				.forEach(id -> ids.add(id.toString()));
		}
		long incomplete = 0;
		for (String id : ids) {
			incomplete += this.jdbc
				.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL AND serialized_event LIKE :id")
				.param("id", "%" + id + "%")
				.query(Long.class)
				.single();
		}
		return incomplete;
	}

	// --- Ledger checks (Design §10.8) ---

	/** A transaction balances: in its one currency, its debits add up to its credits. */
	static void assertBalanced(LedgerTransactionView transaction) {
		Money debits = Money.zero(transaction.currency());
		Money credits = Money.zero(transaction.currency());
		for (LedgerEntryView entry : transaction.entries()) {
			assertThat(entry.amount().currency()).as("entry currency").isEqualTo(transaction.currency());
			if (entry.side() == EntrySide.DEBIT) {
				debits = debits.plus(entry.amount());
			}
			else {
				credits = credits.plus(entry.amount());
			}
		}
		assertThat(transaction.entries()).as(transaction.postingRule() + " entries").hasSizeGreaterThanOrEqualTo(2);
		assertThat(debits.isPositive()).as(transaction.postingRule() + " moves money").isTrue();
		assertThat(debits).as(transaction.postingRule() + " debits equal credits").isEqualTo(credits);
	}

	/**
	 * The ledger's balance check for one currency: across every account of the market, debits
	 * minus credits add up to zero (the trial balance).
	 */
	static void assertTrialBalanceIsZero(List<AccountBalanceView> trialBalance, String currency) {
		assertThat(trialBalance).as(currency + " trial balance").isNotEmpty();
		Money sum = Money.zero(currency);
		for (AccountBalanceView account : trialBalance) {
			sum = sum.plus(account.debitsMinusCredits());
		}
		assertThat(sum).as(currency + " trial balance").isEqualTo(Money.zero(currency));
	}

	// --- Clean-up ---

	/**
	 * Waits for the asynchronous steps, then deletes what the test made: the payment intents with
	 * their attempts and timers, the agreements with their schedules, occurrences and timers, and
	 * the timers of their billing schedules and invoices, so that no timer fires in a later test.
	 * Invoices, payment allocations, billing schedules, ledger entries, earnings, status history and
	 * the audit log stay: most cannot be deleted (append-only), so the tests use fresh records and
	 * assert relative to them.
	 */
	void deleteCreated() {
		awaitQuiet();
		for (UUID intentId : this.intentIds) {
			this.jdbc.sql("DELETE FROM shared_timer WHERE target_id = :intent").param("intent", intentId).update();
			// One statement: the intent and its attempts reference each other.
			this.jdbc.sql("""
					WITH attempts AS (DELETE FROM payment_attempts WHERE intent_id = :intent),
					     shares AS (DELETE FROM payment_intent_invoices WHERE intent_id = :intent)
					DELETE FROM payment_intents WHERE id = :intent
					""").param("intent", intentId).update();
		}
		this.intentIds.clear();
		for (UUID agreementId : this.agreementIds) {
			Map<String, Object> ids = Map.of("agreement", agreementId);
			this.jdbc.sql("""
					DELETE FROM shared_timer WHERE target_id = :agreement
					   OR target_id IN (SELECT id FROM billing_schedules WHERE agreement_id = :agreement)
					   OR target_id IN (SELECT id FROM invoices WHERE agreement_id = :agreement)
					   OR target_id IN (SELECT id FROM change_requests WHERE agreement_id = :agreement)
					""").params(ids).update();
			this.jdbc.sql("UPDATE billing_schedules SET next_issue_at = NULL, ended_at = now() "
					+ "WHERE agreement_id = :agreement AND ended_at IS NULL").params(ids).update();
			this.jdbc.sql("DELETE FROM change_requests WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM occurrences WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM schedules WHERE agreement_id = :agreement").params(ids).update();
			this.jdbc.sql("DELETE FROM agreements WHERE id = :agreement").params(ids).update();
		}
		this.agreementIds.clear();
	}

}
