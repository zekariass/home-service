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

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.ledger.payrules.PayBookVersion;
import com.homeservice.api.ledger.payrules.PayFacts;
import com.homeservice.api.ledger.payrules.PayOutcome;
import com.homeservice.api.ledger.payrules.PayResult;
import com.homeservice.api.ledger.payrules.PayRuleService;
import com.homeservice.api.promotions.InvoiceDiscountStatus;
import com.homeservice.api.promotions.PromotionsFixtures;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * Checkout with a held promotion code (P1.Q1; billing.yaml CHECKOUT STATE, promotions.yaml HOLDS
 * AND CHECKOUT): the amount to pay is the balance less the held discounts, starting an attempt
 * commits the holds as PROMOTION_CODE credit notes and pays the rest, an open intent raised at the
 * old amount is replaced, and the visit facts provider pay is evaluated from are what they were
 * without the discount. Every amount is illustrative (Design §5.2).
 */
@IntegrationTest
class CheckoutPromotionCodeIntegrationTest {

	static final Instant NOW = Instant.parse("2029-05-02T07:00:00Z");

	/** 4 hours at ETB 60.00 plus ETB 40.00 transport (illustrative), as the phase 0 exit test. */
	static final String PAY_BOOK = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "paidTime": {"step": "PT15M", "mode": "UP"},
			 "rules": [
			   {"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "60.00"},
			   {"id": "transport", "type": "ALLOWANCE", "amount": "40.00"}]}
			""";

	static final ConfigAction PAY_BOOK_MAKER = ConfigAction.by(Actor.staff("staff-test-pay-maker"), "admin-console");

	static final ConfigAction PAY_BOOK_CHECKER = ConfigAction.by(Actor.staff("staff-test-pay-checker"), "admin-console");

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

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
	PayRuleService payRules;

	@Autowired
	ConfigVersions versions;

	@Autowired
	@Qualifier("payBookConfigType")
	ConfigType payBookType;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	StringRedisTemplate redis;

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

	@Test
	void anOpenIntentAtTheOldAmountIsReplacedByANewIntentAtTheDiscountedAmount() {
		UUID payer = this.promotions.newPayer();
		String code = activeCode();
		InvoiceView invoice = this.fixtures.issuedInvoice(this.promotions.order(payer), "1250.00");

		// An attempt at the full amount fails: its intent stays OPEN at ETB 1250.00.
		AttemptProgressView failed = start(invoice, payer, "key-promo-0000000001", "1250.00");
		UUID oldIntent = intentOf(invoice);
		this.fake.fail(failed.attempt().id());
		inEthiopia(() -> this.payments.verify(failed.attempt().id()));
		assertThat(intent(oldIntent).status()).isEqualTo(PaymentIntentStatus.OPEN);
		assertThat(intent(oldIntent).amount()).isEqualTo(etb("1250.00"));

		// The payer applies a 10 % code: ETB 125.00 HELD, ETB 1125.00 to pay.
		this.promotions.apply(invoice, payer, code);
		CheckoutView shown = inEthiopia(() -> this.checkout.checkout(invoice.id(), payer));
		assertThat(shown.amountToPay()).isEqualTo(etb("1125.00"));
		assertThatThrownBy(() -> start(invoice, payer, "key-promo-0000000002", "1250.00"))
			.isInstanceOfSatisfying(PaymentCheckoutConflictException.class,
					conflict -> assertThat(conflict.kind()).isEqualTo(PaymentCheckoutConflictException.Kind.AMOUNT_CHANGED));

		AttemptProgressView started = start(invoice, payer, "key-promo-0000000003", "1125.00");

		assertThat(started.attempt().amount()).isEqualTo(etb("1125.00"));
		assertThat(intent(oldIntent).status()).isEqualTo(PaymentIntentStatus.CANCELLED);
		UUID newIntent = this.jdbc
			.sql("SELECT intent_id FROM payment_attempts WHERE id = :attempt")
			.param("attempt", started.attempt().id())
			.query(UUID.class)
			.single();
		assertThat(newIntent).isNotEqualTo(oldIntent);
		assertThat(intent(newIntent).status()).isEqualTo(PaymentIntentStatus.OPEN);
		assertThat(intent(newIntent).amount()).isEqualTo(etb("1125.00"));
		InvoiceView credited = this.fixtures.invoiceNow(invoice.id());
		assertThat(credited.credited()).isEqualTo(etb("125.00"));
		assertThat(credited.balance()).isEqualTo(etb("1125.00"));
		assertThat(inEthiopia(() -> this.invoices.creditNotes(invoice.id()))).singleElement()
			.satisfies(note -> assertThat(note.reason()).isEqualTo(CreditNoteReason.PROMOTION_CODE));
		assertThat(this.promotions.discountStatuses(invoice.id())).containsExactly(InvoiceDiscountStatus.APPLIED.name());

		this.fake.complete(started.attempt().id());
		inEthiopia(() -> this.payments.verify(started.attempt().id()));
		this.fixtures.awaitQuiet();
		InvoiceView paid = this.fixtures.invoiceNow(invoice.id());
		assertThat(paid.status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(paid.paid()).isEqualTo(etb("1125.00"));
	}

	// --- Done when: provider pay is unchanged by a discount ---

	/**
	 * A structural guard, not a test of the pay a provider is finally paid. Provider pay is evaluated
	 * by the assignment module (AssignmentPay, package-private there) from the visit and the pay
	 * book only, once, when the assignment is created; no published API evaluates it for a visit,
	 * and earnings and payouts are not built yet (Plan P1.F1). What can change with a discount is
	 * checked here: committing and paying a discount leaves unchanged the visit facts the pay rules
	 * read, and the pay book evaluates them to the same pay. That the pay rules never read an
	 * invoice, a credit note or a promotion is enforced by {@code PayRulesDependencyTests}.
	 */
	@Test
	void theVisitFactsThePayRulesReadAndTheirPayAreUnchangedByADiscount() {
		UUID payer = this.promotions.newPayer();
		String code = activeCode();
		AgreementView order = this.promotions.order(payer);
		OccurrenceView visit = onlyOccurrence(order);
		PayBookVersion payBook = publishPayBook(visit);
		UUID assignmentId = UuidV7.next();
		PayResult withoutDiscount = inEthiopia(() -> this.payRules.evaluate(payBook, facts(assignmentId, visit)));
		InvoiceView invoice = this.fixtures.issuedInvoice(order, "1250.00");

		this.promotions.apply(invoice, payer, code);
		AttemptProgressView started = start(invoice, payer, "key-promo-0000000011", "1125.00");
		this.fake.complete(started.attempt().id());
		inEthiopia(() -> this.payments.verify(started.attempt().id()));
		this.fixtures.awaitQuiet();
		InvoiceView paid = this.fixtures.invoiceNow(invoice.id());
		assertThat(paid.status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(paid.credited()).isEqualTo(etb("125.00"));

		// The pay rules read the visit as it is now, after the discount was committed and paid.
		OccurrenceView after = onlyOccurrence(order);
		assertThat(facts(assignmentId, after)).isEqualTo(facts(assignmentId, visit));
		PayResult withDiscount = inEthiopia(() -> this.payRules.evaluate(payBook, facts(assignmentId, after)));
		assertThat(withDiscount).isEqualTo(withoutDiscount);
		assertThat(withDiscount.total()).isEqualTo(etb("280.00"));
	}

	private String activeCode() {
		String code = PromotionsFixtures.uniqueCode("CHECKOUT");
		this.promotions.active(PromotionsFixtures.code(code, 10, 1, NOW.plus(Duration.ofDays(30))));
		return code;
	}

	private AttemptProgressView start(InvoiceView invoice, UUID payer, String key, String amount) {
		return inEthiopia(() -> this.checkout.startAttempt(invoice.id(), payer, key,
				new PaymentAttemptRequest(CARD, Money.of(amount, "ETB"), null, false)));
	}

	private UUID intentOf(InvoiceView invoice) {
		List<UUID> intents = this.jdbc.sql("SELECT intent_id FROM payment_intent_invoices WHERE invoice_id = :invoice")
			.param("invoice", invoice.id())
			.query(UUID.class)
			.list();
		assertThat(intents).hasSize(1);
		return intents.getFirst();
	}

	private PaymentIntentView intent(UUID intentId) {
		return inEthiopia(() -> this.payments.get(intentId));
	}

	private OccurrenceView onlyOccurrence(AgreementView order) {
		List<OccurrenceView> occurrences = inEthiopia(() -> this.agreements.occurrences(order.id()));
		assertThat(occurrences).hasSize(1);
		return occurrences.getFirst();
	}

	private PayBookVersion publishPayBook(OccurrenceView visit) {
		String key = "test-promotions-" + UuidV7.next();
		ConfigVersion published = inEthiopia(() -> {
			ConfigVersion draft = this.versions.createDraft(this.payBookType, key, ConfigContent.parse(PAY_BOOK),
					"illustrative", PAY_BOOK_MAKER);
			this.versions.submitForApproval(this.payBookType, draft.id(), null, PAY_BOOK_MAKER);
			return this.versions.approve(this.payBookType, draft.id(), PAY_BOOK_CHECKER);
		});
		assertThat(published.status()).isEqualTo(Status.PUBLISHED);
		return inEthiopia(() -> this.payRules.activeAt(key, visit.startsAt())).orElseThrow();
	}

	private static PayFacts facts(UUID assignmentId, OccurrenceView visit) {
		return PayFacts.of(assignmentId, visit.id(), "cleaning.house", "cleaning", null, visit.startsAt(),
				visit.endsAt(), visit.timeZone(), PayOutcome.COMPLETED);
	}

}
