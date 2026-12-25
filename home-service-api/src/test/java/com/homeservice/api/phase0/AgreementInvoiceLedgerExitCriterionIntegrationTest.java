package com.homeservice.api.phase0;

import static com.homeservice.api.ledger.LedgerAccountType.CUSTOMER_RECEIPTS;
import static com.homeservice.api.ledger.LedgerAccountType.PLATFORM_REVENUE;
import static com.homeservice.api.ledger.LedgerAccountType.PROVIDER_PAYABLES_PENDING;
import static com.homeservice.api.ledger.LedgerAccountType.TAXES_WITHHELD;
import static com.homeservice.api.phase0.Phase0Fixtures.ADDIS_ABABA;
import static com.homeservice.api.phase0.Phase0Fixtures.CHECKER;
import static com.homeservice.api.phase0.Phase0Fixtures.MAKER;
import static com.homeservice.api.phase0.Phase0Fixtures.PAYER;
import static com.homeservice.api.phase0.Phase0Fixtures.TIMEOUT;
import static com.homeservice.api.phase0.Phase0Fixtures.VISIT_PRICE;
import static com.homeservice.api.phase0.Phase0Fixtures.assertBalanced;
import static com.homeservice.api.phase0.Phase0Fixtures.assertEntries;
import static com.homeservice.api.phase0.Phase0Fixtures.assertTrialBalanceIsZero;
import static com.homeservice.api.phase0.Phase0Fixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.billing.BillingCadence;
import com.homeservice.api.billing.BillingScheduleView;
import com.homeservice.api.billing.BillingService;
import com.homeservice.api.billing.CheckoutService;
import com.homeservice.api.billing.InvoiceItem;
import com.homeservice.api.billing.InvoiceKind;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.billing.PaymentAttemptStatus;
import com.homeservice.api.billing.PaymentAttemptView;
import com.homeservice.api.billing.PaymentService;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.ledger.EarningStatus;
import com.homeservice.api.ledger.EarningView;
import com.homeservice.api.ledger.EarningsService;
import com.homeservice.api.ledger.LedgerAccount;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.LedgerService;
import com.homeservice.api.ledger.LedgerTransactionView;
import com.homeservice.api.ledger.NewEarning;
import com.homeservice.api.ledger.PostingLine;
import com.homeservice.api.ledger.payrules.PayBookVersion;
import com.homeservice.api.ledger.payrules.PayFacts;
import com.homeservice.api.ledger.payrules.PayOutcome;
import com.homeservice.api.ledger.payrules.PayResult;
import com.homeservice.api.ledger.payrules.PayRuleService;
import com.homeservice.api.scheduling.agreement.AgreementKind;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.scheduling.agreement.LockReason;
import com.homeservice.api.scheduling.agreement.OccurrenceStatus;
import com.homeservice.api.scheduling.agreement.OccurrenceView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

/**
 * Phase 0 exit criterion 4 (Plan §4): "An agreement created in a test generates occurrences and an
 * invoice, and posts balanced ledger entries."
 * <p>
 * Each test creates an agreement through the scheduling module's published entry point, as the
 * booking module will on acceptance (Plan P1.A1), and starts its billing schedule in the same way.
 * It then checks what each module did through its published API: the occurrences the schedule
 * generated, the first invoice billing issued (with its visits locked as invoiced), the payment of
 * that invoice through the fake gateway, billing confirming the agreement's first payment, the
 * provider's earning for the visit from the pay rules, and the ledger transactions of the flow:
 * each one balances and has exactly the entries its posting rule gives (accounts, sides and
 * amounts), and the market's ETB trial balance is zero.
 * <p>
 * The ledger has no posting for an issued invoice: it has no receivable account and the revenue
 * treatment is an open question (P0.26 and P0.27 pull requests). The flow's ledger entries are
 * therefore the payment's {@code payment-received} and the provider's {@code earning-accrued}.
 * Fulfilment (P1.E1) will record the earning when a visit completes; until then this test
 * records it the way fulfilment will, from the pay rules' result. Every value is illustrative.
 */
@IntegrationTest
class AgreementInvoiceLedgerExitCriterionIntegrationTest {

	/** Monday 2 May 2033, 09:00 in Addis Ababa. */
	static final Instant NOW = Instant.parse("2033-05-02T06:00:00Z");

	/** An illustrative pay book: ETB 60.00 an hour in 15-minute steps, plus a transport allowance of ETB 40.00. */
	static final String PAY_BOOK = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "paidTime": {"step": "PT15M", "mode": "UP"},
			 "rules": [
			   {"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "60.00"},
			   {"id": "transport", "type": "ALLOWANCE", "amount": "40.00"}]}
			""";

	@LocalServerPort
	int port;

	@Autowired
	AgreementService agreements;

	@Autowired
	BillingService billing;

	@Autowired
	InvoiceService invoices;

	@Autowired
	PaymentService payments;

	@Autowired
	CheckoutService checkout;

	@Autowired
	FakePaymentGateway gateway;

	@Autowired
	LedgerService ledger;

	@Autowired
	EarningsService earnings;

	@Autowired
	PayRuleService payRules;

	@Autowired
	ConfigVersions versions;

	@Autowired
	List<ConfigType> configTypes;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	@RegisterExtension
	final TestOutcome outcome = new TestOutcome();

	Phase0Fixtures fixtures;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new Phase0Fixtures(this.agreements, this.payments, this.checkout, this.gateway, this.ledger,
				this.jdbc, this.clock, this.port);
	}

	@AfterEach
	void cleanUp() {
		this.fixtures.deleteCreated(this.outcome.failed());
		this.clock.useSystemTime();
	}

	@Test
	void aOneTimeOrderGeneratesItsVisitAndAnInvoiceAndPostsBalancedLedgerEntries() {
		LocalDate visitDay = LocalDate.of(2033, 5, 12);
		AgreementView order = this.fixtures.oneTimeOrder(visitDay, VISIT_PRICE);

		// Scheduling: the agreement awaits its first payment, and its one visit is generated.
		assertThat(order.kind()).isEqualTo(AgreementKind.ONE_TIME_ORDER);
		assertThat(order.status()).isEqualTo(AgreementStatus.AWAITING_PAYMENT);
		OccurrenceView visit = onlyOccurrence(order);
		assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
		assertThat(visit.startsAt()).isEqualTo(visitDay.atTime(LocalTime.of(9, 0)).atZone(ADDIS_ABABA).toInstant());
		assertThat(visit.endsAt()).isEqualTo(visit.startsAt().plus(Duration.ofHours(4)));
		assertThat(visit.timeZone()).isEqualTo(ADDIS_ABABA);

		// Billing: starting the schedule issues the order's invoice for its visit, and locks the visit.
		BillingScheduleView schedule = inEthiopia(() -> this.billing.startBilling(order.id(), "customer-app"));
		assertThat(schedule.cadence()).isEqualTo(BillingCadence.SINGLE);
		InvoiceView invoice = onlyInvoice(order);
		assertThat(invoice.kind()).isEqualTo(InvoiceKind.PERIOD);
		assertThat(invoice.status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(invoice.number()).isNotBlank();
		assertThat(invoice.payerCustomerId()).isEqualTo(PAYER);
		assertThat(invoice.total()).isEqualTo(VISIT_PRICE);
		assertThat(invoice.lines()).singleElement().satisfies(line -> {
			assertThat(line.item()).isEqualTo(InvoiceItem.VISIT);
			assertThat(line.quantity()).isEqualTo(1);
			assertThat(line.occurrenceId()).isEqualTo(visit.id());
		});
		assertThat(onlyOccurrence(order).locks()).contains(LockReason.INVOICED);

		// Paying the invoice confirms the agreement and posts the payment to the ledger.
		PaymentAttemptView payment = payAndAwaitConfirmation(order, invoice);
		List<LedgerTransactionView> paymentPostings = this.fixtures.ledgerTransactionsOfPayment(payment.id());
		assertThat(paymentPostings).singleElement().satisfies(posting -> {
			assertThat(posting.postingRule()).isEqualTo("payment-received");
			assertBalanced(posting);
			assertPaymentReceived(posting, VISIT_PRICE);
		});

		// The visit is done: the provider's pay from the pay book in force accrues as an earning.
		String payBookKey = publishPayBook();
		this.clock.fixAt(visit.endsAt().plus(Duration.ofHours(1)));
		EarningView earning = recordEarningFor(visit, payBookKey);
		assertThat(earning.status()).isEqualTo(EarningStatus.PENDING);
		// 4 hours at ETB 60.00 plus ETB 40.00 transport (illustrative).
		assertThat(earning.gross()).isEqualTo(Money.of("280.00", "ETB"));
		List<LedgerTransactionView> earningPostings = inEthiopia(() -> this.earnings.postingsOf(earning.id()));
		assertThat(earningPostings).singleElement().satisfies(posting -> {
			assertThat(posting.postingRule()).isEqualTo("earning-accrued");
			assertBalanced(posting);
			assertEarningAccrued(posting, earning);
		});

		assertTrialBalanceIsZero(inEthiopia(() -> this.ledger.trialBalance("ETB")), "ETB");
	}

	@Test
	void aRecurringPlanGeneratesItsVisitsAndItsFirstCycleInvoiceAndPostsBalancedLedgerEntries() {
		// Monday, Wednesday and Friday at 09:00 for 3 weeks from Wednesday 4 May: 9 visits in one cycle.
		AgreementView plan = this.fixtures.plan(LocalDate.of(2033, 5, 4), 3, VISIT_PRICE);

		assertThat(plan.kind()).isEqualTo(AgreementKind.RECURRING_PLAN);
		assertThat(plan.status()).isEqualTo(AgreementStatus.AWAITING_PAYMENT);
		List<OccurrenceView> visits = inEthiopia(() -> this.agreements.occurrences(plan.id()));
		assertThat(visits).extracting(visit -> visit.startsAt().atZone(ADDIS_ABABA).toLocalDate())
			.containsExactly(LocalDate.of(2033, 5, 4), LocalDate.of(2033, 5, 6), LocalDate.of(2033, 5, 9),
					LocalDate.of(2033, 5, 11), LocalDate.of(2033, 5, 13), LocalDate.of(2033, 5, 16),
					LocalDate.of(2033, 5, 18), LocalDate.of(2033, 5, 20), LocalDate.of(2033, 5, 23));
		assertThat(visits).allSatisfy(visit -> {
			assertThat(visit.status()).isEqualTo(OccurrenceStatus.SCHEDULED);
			assertThat(visit.startsAt().atZone(ADDIS_ABABA).toLocalTime()).isEqualTo(LocalTime.of(9, 0));
		});

		BillingScheduleView schedule = inEthiopia(() -> this.billing.startBilling(plan.id(), "customer-app"));
		assertThat(schedule.cadence()).isEqualTo(BillingCadence.CYCLE);
		InvoiceView invoice = onlyInvoice(plan);
		assertThat(invoice.status()).isEqualTo(InvoiceStatus.ISSUED);
		assertThat(invoice.periodNumber()).isZero();
		assertThat(invoice.periodStartsOn()).isEqualTo(LocalDate.of(2033, 5, 4));
		assertThat(invoice.lines()).singleElement().satisfies(line -> {
			assertThat(line.item()).isEqualTo(InvoiceItem.VISIT);
			assertThat(line.quantity()).isEqualTo(9);
			assertThat(line.unitAmount()).isEqualTo(VISIT_PRICE);
		});
		assertThat(invoice.total()).isEqualTo(Money.of("12730.50", "ETB"));
		assertThat(inEthiopia(() -> this.agreements.occurrences(plan.id())))
			.allSatisfy(visit -> assertThat(visit.locks()).contains(LockReason.INVOICED));

		PaymentAttemptView payment = payAndAwaitConfirmation(plan, invoice);
		assertThat(this.fixtures.ledgerTransactionsOfPayment(payment.id())).singleElement().satisfies(posting -> {
			assertThat(posting.postingRule()).isEqualTo("payment-received");
			assertBalanced(posting);
			assertPaymentReceived(posting, Money.of("12730.50", "ETB"));
		});
		assertTrialBalanceIsZero(inEthiopia(() -> this.ledger.trialBalance("ETB")), "ETB");
	}

	private PaymentAttemptView payAndAwaitConfirmation(AgreementView agreement, InvoiceView invoice) {
		PaymentAttemptView payment = this.fixtures.payWithFakeGateway(invoice.id());
		assertThat(payment.status()).isEqualTo(PaymentAttemptStatus.SUCCEEDED);
		InvoiceView paid = inEthiopia(() -> this.invoices.get(invoice.id()));
		assertThat(paid.status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(paid.balance()).isEqualTo(Money.zero("ETB"));
		// Billing confirms the first payment on the agreement, as its transition table expects.
		await().alias("the agreement is confirmed (ACTIVE)")
			.atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.agreements.get(agreement.id())).status() == AgreementStatus.ACTIVE);
		// And every listener after it (timer cancellation, billing catch-up) is done before the test
		// moves the clock on.
		this.fixtures.awaitQuiet();
		return payment;
	}

	/**
	 * {@code payment-received}: the whole receipt debited to customer receipts and credited to
	 * platform revenue (ledger PostingRules; its revenue treatment is an open question there).
	 */
	private static void assertPaymentReceived(LedgerTransactionView posting, Money amount) {
		assertEntries(posting, PostingLine.debit(LedgerAccount.platform(CUSTOMER_RECEIPTS, "ETB"), amount),
				PostingLine.credit(LedgerAccount.platform(PLATFORM_REVENUE, "ETB"), amount));
	}

	/**
	 * {@code earning-accrued}: the gross pay (ETB 280.00) debited to platform revenue, the net pay
	 * credited to the provider's pending payables, and any withholding to taxes withheld. The
	 * market's withholding is the ledger's illustrative placeholder (none), so the net is the gross;
	 * the expected lines follow the earning's own split so they stay right when it is decided.
	 */
	private static void assertEarningAccrued(LedgerTransactionView posting, EarningView earning) {
		Money gross = Money.of("280.00", "ETB");
		assertThat(earning.net().plus(earning.withheld())).as("net plus withheld").isEqualTo(gross);
		List<PostingLine> expected = new ArrayList<>();
		expected.add(PostingLine.debit(LedgerAccount.platform(PLATFORM_REVENUE, "ETB"), gross));
		expected.add(PostingLine.credit(
				LedgerAccount.provider(PROVIDER_PAYABLES_PENDING, earning.providerId(), "ETB"), earning.net()));
		if (earning.withheld().isPositive()) {
			expected.add(PostingLine.credit(LedgerAccount.platform(TAXES_WITHHELD, "ETB"), earning.withheld()));
		}
		assertEntries(posting, expected.toArray(PostingLine[]::new));
	}

	/** Publishes {@link #PAY_BOOK} through maker-checker approval under a fresh key, in force now. */
	private String publishPayBook() {
		String payBookKey = "test-phase0-" + UuidV7.next();
		ConfigType payBookType = this.configTypes.stream()
			.filter(type -> type.name().equals("ledger.pay-book"))
			.findFirst()
			.orElseThrow();
		ConfigVersion published = inEthiopia(() -> {
			ConfigVersion draft = this.versions.createDraft(payBookType, payBookKey, ConfigContent.parse(PAY_BOOK),
					"illustrative", MAKER);
			this.versions.submitForApproval(payBookType, draft.id(), null, MAKER);
			return this.versions.approve(payBookType, draft.id(), CHECKER);
		});
		assertThat(published.status()).isEqualTo(Status.PUBLISHED);
		return payBookKey;
	}

	/**
	 * Records the provider's earning for a completed visit as fulfilment will (P1.E1): the pay book
	 * in force at the visit's start, evaluated for the visit's facts, recorded once per assignment
	 * and occurrence.
	 */
	private EarningView recordEarningFor(OccurrenceView visit, String payBookKey) {
		UUID providerId = UuidV7.next();
		UUID assignmentId = UuidV7.next();
		PayBookVersion inForce = inEthiopia(() -> this.payRules.activeAt(payBookKey, visit.startsAt())).orElseThrow();
		PayResult pay = inEthiopia(() -> this.payRules.evaluate(inForce, PayFacts.of(assignmentId, visit.id(),
				"cleaning.house", "cleaning", null, visit.startsAt(), visit.endsAt(), visit.timeZone(),
				PayOutcome.COMPLETED)));
		return inEthiopia(() -> this.earnings.recordEarning(
				new NewEarning(pay.sourceKey(), providerId, LedgerReference.of("scheduling.occurrence", visit.id()),
						pay.payRuleVersion(), pay.total(), visit.endsAt()),
				Actor.system("phase0-fulfilment-stand-in"), "fulfilment"));
	}

	private OccurrenceView onlyOccurrence(AgreementView agreement) {
		List<OccurrenceView> occurrences = inEthiopia(() -> this.agreements.occurrences(agreement.id()));
		assertThat(occurrences).hasSize(1);
		return occurrences.getFirst();
	}

	private InvoiceView onlyInvoice(AgreementView agreement) {
		List<InvoiceView> issued = inEthiopia(() -> this.invoices.findByAgreement(agreement.id()));
		assertThat(issued).hasSize(1);
		return issued.getFirst();
	}

}
