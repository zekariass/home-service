package com.homeservice.api.fulfilment;

import static com.homeservice.api.fulfilment.FulfilmentTestData.ETHIOPIA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.versioning.ConfigAction;
import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle.Status;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.billing.BillingService;
import com.homeservice.api.billing.InvoiceNumberingNotConfiguredException;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.fulfilment.persistence.LateCancellationQueries;
import com.homeservice.api.fulfilment.persistence.NoAccessReportRepository;
import com.homeservice.api.fulfilment.persistence.VisitRepository;
import com.homeservice.api.ledger.EarningView;
import com.homeservice.api.ledger.EarningsService;
import com.homeservice.api.scheduling.agreement.ChangeRequestService;
import com.homeservice.api.scheduling.agreement.ChangeRequestStatus;
import com.homeservice.api.scheduling.agreement.ChangeRequestView;
import com.homeservice.api.scheduling.agreement.NewChangeRequest;
import com.homeservice.api.scheduling.policy.ChargeOutcome;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;

/**
 * A late cancellation's money (Plan P1.E1 "done when": "A late cancellation produces both the
 * customer fee invoice and the provider's share"): an applied late skip invoices the fee its
 * cancellation policy stored and records the pay rules' late-cancellation share as the provider's
 * earning, each exactly once. The policy and the pay book are published here with ILLUSTRATIVE
 * values (Design §5.2; decision D1 is open): 50% of the price under 24 hours' notice with the
 * provider compensated, and 50% of the base pay (ETB 60.00 an hour) as the share.
 */
@IntegrationTest
class LateCancellationIntegrationTest {

	/** Tuesday 5 September 2028, 09:00 in Addis Ababa: no public holiday. */
	static final Instant START = Instant.parse("2028-09-05T06:00:00Z");

	static final Duration LENGTH = Duration.ofHours(3);

	/** ILLUSTRATIVE: free with 24 hours' notice, then 50% of the price, the provider compensated. */
	static final String CANCELLATION_POLICY = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "tiers": [
			   {"minNotice": "PT24H", "charge": {"type": "FREE"}, "providerCompensated": false},
			   {"minNotice": "PT0S", "charge": {"type": "PERCENTAGE_OF_PRICE", "percent": "50"},
			    "providerCompensated": true}],
			 "afterStart": {"charge": {"type": "NOT_ALLOWED"}, "providerCompensated": false}}
			""";

	/** ILLUSTRATIVE: ETB 60.00 an hour, a transport allowance, and 50% of the base pay when cancelled late. */
	static final String PAY_BOOK = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "paidTime": {"step": "PT15M", "mode": "UP"},
			 "rules": [
			   {"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "60.00"},
			   {"id": "transport", "type": "ALLOWANCE", "amount": "40.00"},
			   {"id": "late-cancellation", "type": "LATE_CANCELLATION_SHARE", "percent": "50", "basis": "BASE_PAY"}]}
			""";

	/** The same pay book without a share rule. */
	static final String PAY_BOOK_WITHOUT_SHARE = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "paidTime": {"step": "PT15M", "mode": "UP"},
			 "rules": [{"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "60.00"}]}
			""";

	/** ILLUSTRATIVE: the same pay book with a share of 0% (the provider is owed nothing). */
	static final String PAY_BOOK_ZERO_SHARE = """
			{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
			 "paidTime": {"step": "PT15M", "mode": "UP"},
			 "rules": [
			   {"id": "standard-hourly", "type": "HOURLY_RATE", "rate": "60.00"},
			   {"id": "late-cancellation", "type": "LATE_CANCELLATION_SHARE", "percent": "0", "basis": "BASE_PAY"}]}
			""";

	static final ConfigAction MAKER = ConfigAction.by(Actor.staff("staff-test-e1b-maker"), "test");

	static final ConfigAction CHECKER = ConfigAction.by(Actor.staff("staff-test-e1b-checker"), "test");

	static final Actor STAFF = Actor.staff("01a2b000-0000-7000-8000-0000000e1b01");

	static final UUID STAFF_USER = UUID.fromString("01a2b000-0000-7000-8000-0000000e1c01");

	@Autowired
	ApplicationContext context;

	@Autowired
	ChangeRequestService changeRequests;

	@Autowired
	EarningsService earnings;

	@Autowired
	LateCancellations lateCancellations;

	@Autowired
	LateCancellationQueries queries;

	@Autowired
	ConfigVersions versions;

	@Autowired
	List<ConfigType> configTypes;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	InvoiceService invoices;

	@Autowired
	BillingService billing;

	@Autowired
	ProviderVisitService providerVisits;

	@Autowired
	StaffVisitService staffVisits;

	@Autowired
	TestClock clock;

	FulfilmentTestData data;

	JdbcClient jdbc;

	String policyKey;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(START.minus(Duration.ofDays(3)));
		this.data = new FulfilmentTestData(this.context);
		this.jdbc = this.data.jdbc();
		this.policyKey = "test-e1b-" + UuidV7.next();
		publish("scheduling.cancellation-policy", this.policyKey, CANCELLATION_POLICY);
	}

	@AfterEach
	void tearDown() {
		this.data.deleteAll();
		this.clock.useSystemTime();
	}

	// --- Done when: a late cancellation produces both the customer fee invoice and the provider's share ---

	@Test
	void aLateSkipProducesTheCustomerFeeInvoiceAndTheProvidersShare() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);

		ChangeRequestView applied = lateSkip(visit);

		assertThat(applied.chargeOutcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(applied.charge()).isEqualTo(Money.of("625.00", "ETB"));
		awaitRecorded(applied.id());
		List<Map<String, Object>> invoices = invoicesOf(visit.agreementId());
		assertThat(invoices).singleElement().satisfies(invoice -> {
			assertThat(invoice).containsEntry("kind", "ADDITIONAL").containsEntry("status", "ISSUED");
			assertThat((BigDecimal) invoice.get("total_amount")).isEqualByComparingTo("625.00");
		});
		assertThat(linesOf((UUID) invoices.getFirst().get("id"))).singleElement().satisfies(line -> {
			assertThat(line).containsEntry("item", "LATE_CANCELLATION_FEE").containsEntry("occurrence_id",
					visit.occurrenceId());
			assertThat((BigDecimal) line.get("amount")).isEqualByComparingTo("625.00");
		});
		// 3 hours at ETB 60.00 is ETB 180.00 of base pay; the share is half of it, and replaces the
		// allowance (the pay rules' late-cancellation stage).
		assertThat(earningsOf(visit.leadProviderId())).singleElement().satisfies(earning -> {
			assertThat(earning.gross()).isEqualTo(Money.of("90.00", "ETB"));
			assertThat(earning.sourceKey())
				.isEqualTo("assignment:" + visit.leadAssignmentId() + ":occurrence:" + visit.occurrenceId() + ":pay");
			assertThat(earning.reference().id()).isEqualTo(visit.occurrenceId());
		});
		assertThat(shares(applied.id())).extracting(LateCancellationQueries.ShareRow::outcome)
			.containsExactly("EARNING_RECORDED");
	}

	@Test
	void everyAcceptedProviderOfATeamGetsTheirShare() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook, true);

		ChangeRequestView applied = lateSkip(visit);

		awaitRecorded(applied.id());
		assertThat(earningsOf(visit.leadProviderId())).hasSize(1);
		assertThat(earningsOf(visit.helperProviderId())).singleElement()
			.satisfies(earning -> assertThat(earning.gross()).isEqualTo(Money.of("90.00", "ETB")));
		assertThat(invoicesOf(visit.agreementId())).hasSize(1);
	}

	@Test
	void aSecondDeliveryOfTheSameCancellationInvoicesNothingAndPaysNothingMore() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		ChangeRequestView applied = lateSkip(visit);
		awaitRecorded(applied.id());

		// A redelivery whose ProcessedEvents record is gone, or a second event for the same request.
		boolean again = MarketScope.call(ETHIOPIA,
				() -> this.transactions.execute(status -> this.lateCancellations.record(applied.id())));

		assertThat(again).isFalse();
		assertThat(invoicesOf(visit.agreementId())).hasSize(1);
		assertThat(earningsOf(visit.leadProviderId())).hasSize(1);
		assertThat(shares(applied.id())).hasSize(1);
	}

	@Test
	void twoConcurrentDeliveriesInvoiceTheFeeOnce() throws Exception {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		ChangeRequestView applied = lateSkip(visit);
		awaitRecorded(applied.id());
		// Remove what the listener recorded (its invoice cannot be deleted, so count from here), and
		// let two deliveries race for the same request.
		this.jdbc.sql("DELETE FROM fulfilment_late_cancellation_shares WHERE late_cancellation_id IN "
				+ "(SELECT id FROM fulfilment_late_cancellations WHERE change_request_id = :id)")
			.param("id", applied.id())
			.update();
		this.jdbc.sql("DELETE FROM fulfilment_late_cancellations WHERE change_request_id = :id")
			.param("id", applied.id())
			.update();
		int invoicesBefore = invoicesOf(visit.agreementId()).size();

		CountDownLatch go = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		List<Future<Boolean>> results = new ArrayList<>();
		try {
			for (int i = 0; i < 2; i++) {
				results.add(pool.submit(() -> {
					go.await();
					return MarketScope.call(ETHIOPIA,
							() -> this.transactions.execute(status -> this.lateCancellations.record(applied.id())));
				}));
			}
			go.countDown();
			List<Boolean> recorded = new ArrayList<>();
			for (Future<Boolean> result : results) {
				recorded.add(result.get(60, TimeUnit.SECONDS));
			}
			assertThat(recorded).containsExactlyInAnyOrder(true, false);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(invoicesOf(visit.agreementId())).hasSize(invoicesBefore + 1);
		// The earning is the ledger's, idempotent by its source key: still one.
		assertThat(earningsOf(visit.leadProviderId())).hasSize(1);
	}

	@Test
	void aPayBookWithoutAShareRuleStillInvoicesTheFeeAndPaysNoGuessedShare() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK_WITHOUT_SHARE);
		Visit visit = visit(payBook);

		ChangeRequestView applied = lateSkip(visit);

		awaitRecorded(applied.id());
		assertThat(invoicesOf(visit.agreementId())).hasSize(1);
		assertThat(earningsOf(visit.leadProviderId())).isEmpty();
		assertThat(shares(applied.id())).extracting(LateCancellationQueries.ShareRow::outcome)
			.containsExactly("NO_SHARE_RULE");
	}

	@Test
	void aZeroShareIsRecordedAndNoEarningIsPosted() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK_ZERO_SHARE);
		Visit visit = visit(payBook);

		ChangeRequestView applied = lateSkip(visit);

		awaitRecorded(applied.id());
		assertThat(invoicesOf(visit.agreementId())).hasSize(1);
		assertThat(earningsOf(visit.leadProviderId())).isEmpty();
		assertThat(shares(applied.id())).extracting(LateCancellationQueries.ShareRow::outcome)
			.containsExactly("ZERO_SHARE");
	}

	@Test
	void anAssignmentWhoseSkillCannotBeWorkedOutIsNotPaidAGuess() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		// No slot skill, and the provider holds no skill of the category.
		Visit visit = visit(payBook, false, null);

		ChangeRequestView applied = lateSkip(visit);

		awaitRecorded(applied.id());
		assertThat(earningsOf(visit.leadProviderId())).isEmpty();
		assertThat(shares(applied.id())).extracting(LateCancellationQueries.ShareRow::outcome)
			.containsExactly("PAY_FACTS_UNKNOWN");
		assertThat(invoicesOf(visit.agreementId())).hasSize(1);
	}

	// --- Who is owed: the assignments ACCEPTED when the occurrence was cancelled ---

	@Test
	void aLeadReplacedBeforeTheLateSkipIsNotPaidOnlyTheReplacementIs() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		UUID replacementProvider = this.data.provider(UuidV7.next(), "Bekele");
		UUID replacement = this.data.replace(visit.leadAssignmentId(), replacementProvider, "RELEASED_BY_STAFF",
				this.clock.instant());

		ChangeRequestView applied = lateSkip(visit);

		awaitRecorded(applied.id());
		assertThat(earningsOf(visit.leadProviderId())).isEmpty();
		assertThat(earningsOf(replacementProvider)).singleElement()
			.satisfies(earning -> assertThat(earning.gross()).isEqualTo(Money.of("90.00", "ETB")));
		assertThat(shares(applied.id())).singleElement().satisfies(share -> {
			assertThat(share.assignmentId()).isEqualTo(replacement);
			assertThat(share.outcome()).isEqualTo("EARNING_RECORDED");
		});
	}

	@Test
	void aLeadReleasedForAnEarlierRetimingIsNotOwedTheLaterCancellation() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		UUID replacementProvider = this.data.provider(UuidV7.next(), "Bekele");
		// Released when an earlier change retimed the visit, three days before this cancellation.
		UUID replacement = this.data.replace(visit.leadAssignmentId(), replacementProvider, "OCCURRENCE_RETIMED",
				this.clock.instant());

		ChangeRequestView applied = lateSkip(visit);

		awaitRecorded(applied.id());
		assertThat(earningsOf(visit.leadProviderId())).isEmpty();
		assertThat(shares(applied.id())).extracting(LateCancellationQueries.ShareRow::assignmentId)
			.containsExactly(replacement);
	}

	@Test
	void aLeadReleasedForAnotherReasonAfterTheDecisionIsNotOwed() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		UUID replacementProvider = this.data.provider(UuidV7.next(), "Bekele");
		// The lead withdrew after the skip was decided (START - 20h + 5m): released, but not because
		// the occurrence ended or moved, so not owed the share however late the release.
		UUID replacement = this.data.replace(visit.leadAssignmentId(), replacementProvider, "PROVIDER_WITHDREW",
				START.minus(Duration.ofHours(20)).plus(Duration.ofMinutes(10)));

		ChangeRequestView applied = lateSkip(visit);

		awaitRecorded(applied.id());
		assertThat(earningsOf(visit.leadProviderId())).isEmpty();
		assertThat(shares(applied.id())).extracting(LateCancellationQueries.ShareRow::assignmentId)
			.containsExactly(replacement);
	}

	// --- No access (D7): the providers' shares once a report is confirmed, and no second charge ---

	@Test
	void aConfirmedNoAccessVisitOfABilledOrderIsChargedItsPriceOnceAndPaysTheShareOnce() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook, false, "test-cleaner", true);
		// Billed as booking bills every agreement it creates: the order's invoice charges the visit.
		MarketScope.run(ETHIOPIA, () -> this.billing.startBilling(visit.agreementId(), "customer-app"));
		assertThat(chargedFor(visit)).isEqualByComparingTo("1250.00");

		confirmNoAccess(visit);

		LateCancellationQueries.LateCancellationRow row = awaitNoAccess(visit);
		assertThat(row.changeRequestId()).isNull();
		assertThat(row.providerCompensated()).isTrue();
		// The customer pays the full price of the visit (D7), already invoiced: nothing more.
		assertThat(row.fee()).isNull();
		assertThat(row.invoiceId()).isNull();
		assertThat(invoicesOf(visit.agreementId())).isEmpty();
		assertThat(chargedFor(visit)).isEqualByComparingTo("1250.00");
		// The pay book's LATE_CANCELLED share ("cancels or denies access late"), as for a late skip.
		assertThat(earningsOf(visit.leadProviderId())).singleElement()
			.satisfies(earning -> assertThat(earning.gross()).isEqualTo(Money.of("90.00", "ETB")));
		assertThat(MarketScope.call(ETHIOPIA, () -> this.queries.shares(row.id())))
			.extracting(LateCancellationQueries.ShareRow::outcome)
			.containsExactly("EARNING_RECORDED");

		// A second delivery, or a redelivery whose ProcessedEvents record is gone, records nothing.
		assertThat(recordNoAccessAgain(visit)).isFalse();
		assertThat(chargedFor(visit)).isEqualByComparingTo("1250.00");
		assertThat(earningsOf(visit.leadProviderId())).hasSize(1);
	}

	@Test
	void aLeadReleasedForAnEarlierRetimingIsNotOwedTheNoAccessShare() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		UUID replacementAccount = UuidV7.next();
		UUID replacementProvider = this.data.provider(replacementAccount, "Bekele");
		// Released when an earlier change retimed the visit, three days before the confirmation.
		UUID replacement = this.data.replace(visit.leadAssignmentId(), replacementProvider, "OCCURRENCE_RETIMED",
				this.clock.instant());

		confirmNoAccess(visit, replacementAccount);

		LateCancellationQueries.LateCancellationRow row = awaitNoAccess(visit);
		assertThat(earningsOf(visit.leadProviderId())).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> this.queries.shares(row.id())))
			.extracting(LateCancellationQueries.ShareRow::assignmentId)
			.containsExactly(replacement);
	}

	@Test
	void aRejectedNoAccessReportChargesNothing() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		this.clock.fixAt(START.plus(Duration.ofMinutes(20)));
		reportNoAccess(visit);
		long version = MarketScope.call(ETHIOPIA, () -> this.staffVisits.get(visit.occurrenceId())).lockVersion();
		MarketScope.call(ETHIOPIA, () -> this.staffVisits.decideNoAccess(visit.occurrenceId(), version,
				NoAccessDecision.REJECT, "Customer is home", STAFF_USER));
		// Nothing to settle: the occurrence is not NO_ACCESS.
		assertThat(recordNoAccessAgain(visit)).isFalse();
		assertThat(MarketScope.call(ETHIOPIA, () -> this.queries.findNoAccess(visit.occurrenceId()))).isEmpty();
		assertThat(invoicesOf(visit.agreementId())).isEmpty();
		assertThat(earningsOf(visit.leadProviderId())).isEmpty();
	}

	// --- A refusal of billing or the ledger: recorded, the rest settled, alerted once, never retried ---

	@Test
	void aShareTheLedgerRefusesIsRecordedAndTheFeeIsStillInvoiced() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		ChangeRequestView applied = lateSkip(visit);
		awaitRecorded(applied.id());
		forget(applied.id());
		int invoicesBefore = invoicesOf(visit.agreementId()).size();
		// The ledger refusing as it does when the net pay after withholding is not positive: inside the
		// caller's transaction, which a joined transactional service marks for rollback.
		EarningsService refusing = Mockito.mock(EarningsService.class);
		Mockito.when(refusing.recordEarning(Mockito.any(), Mockito.any(), Mockito.anyString()))
			.thenAnswer(call -> joined(() -> {
				throw new IllegalArgumentException("An earning's net pay after withholding must be positive");
			}));
		double alertsBefore = unsettledCount("share");

		boolean recorded = record(lateCancellations(this.invoices, refusing), applied.id());

		assertThat(recorded).isTrue();
		assertThat(invoicesOf(visit.agreementId())).hasSize(invoicesBefore + 1);
		assertThat(MarketScope.call(ETHIOPIA, () -> this.queries.findByChangeRequest(applied.id())))
			.hasValueSatisfying(row -> {
				assertThat(row.invoiceId()).isNotNull();
				assertThat(row.feeRefusal()).isNull();
			});
		assertThat(shares(applied.id())).singleElement().satisfies(share -> {
			assertThat(share.outcome()).isEqualTo("LEDGER_REFUSED");
			assertThat(share.refusal()).isEqualTo("LEDGER_REFUSED_EARNING");
			assertThat(share.earningId()).isNull();
		});
		// Asked once, recorded, alerted once; a redelivery asks nothing again.
		assertThat(record(lateCancellations(this.invoices, refusing), applied.id())).isFalse();
		Mockito.verify(refusing, Mockito.times(1)).recordEarning(Mockito.any(), Mockito.any(), Mockito.anyString());
		assertThat(unsettledCount("share")).isEqualTo(alertsBefore + 1);
	}

	@Test
	void aMarketWithoutInvoiceNumberingRecordsTheFeeUninvoicedAndStillPaysTheShare() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		ChangeRequestView applied = lateSkip(visit);
		awaitRecorded(applied.id());
		forget(applied.id());
		int invoicesBefore = invoicesOf(visit.agreementId()).size();
		// Billing refusing to issue as it does in a market without a number series (decision D6).
		InvoiceService refusing = Mockito.mock(InvoiceService.class);
		Mockito.when(refusing.createDraft(Mockito.any(), Mockito.any(), Mockito.any(), Mockito.anyString()))
			.thenAnswer(call -> this.invoices.createDraft(call.getArgument(0), call.getArgument(1),
					call.getArgument(2), call.getArgument(3)));
		Mockito.when(refusing.issue(Mockito.any(), Mockito.any(), Mockito.anyString()))
			.thenAnswer(call -> joined(() -> {
				throw new InvoiceNumberingNotConfiguredException("ADDITIONAL");
			}));
		double alertsBefore = unsettledCount("fee");

		boolean recorded = record(lateCancellations(refusing, this.earnings), applied.id());

		assertThat(recorded).isTrue();
		assertThat(invoicesOf(visit.agreementId())).hasSize(invoicesBefore);
		assertThat(MarketScope.call(ETHIOPIA, () -> this.queries.findByChangeRequest(applied.id())))
			.hasValueSatisfying(row -> {
				assertThat(row.invoiceId()).isNull();
				assertThat(row.fee()).isEqualTo(Money.of("625.00", "ETB"));
				assertThat(row.feeRefusal()).isEqualTo("INVOICE_NUMBERING_NOT_CONFIGURED");
			});
		assertThat(shares(applied.id())).extracting(LateCancellationQueries.ShareRow::outcome)
			.containsExactly("EARNING_RECORDED");
		assertThat(record(lateCancellations(refusing, this.earnings), applied.id())).isFalse();
		Mockito.verify(refusing, Mockito.times(1)).issue(Mockito.any(), Mockito.any(), Mockito.anyString());
		assertThat(unsettledCount("fee")).isEqualTo(alertsBefore + 1);
	}

	@Test
	void aSkipWithEnoughNoticeChargesNothingAndOwesNothing() {
		ConfigVersion payBook = publish("ledger.pay-book", "test-e1b-" + UuidV7.next(), PAY_BOOK);
		Visit visit = visit(payBook);
		// Three days before: free under the policy, the provider not compensated.
		ChangeRequestView requested = MarketScope.call(ETHIOPIA, () -> this.changeRequests
			.request(new NewChangeRequest.Skip(visit.occurrenceId()), customer(visit), "customer-app", null));
		ChangeRequestView applied = MarketScope.call(ETHIOPIA,
				() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null));
		assertThat(applied.chargeOutcome()).isEqualTo(ChargeOutcome.FREE);

		awaitListeners(applied.id());
		assertThat(MarketScope.call(ETHIOPIA, () -> this.queries.findByChangeRequest(applied.id()))).isEmpty();
		assertThat(invoicesOf(visit.agreementId())).isEmpty();
		assertThat(earningsOf(visit.leadProviderId())).isEmpty();
	}

	// --- Helpers ---

	record Visit(UUID occurrenceId, UUID agreementId, UUID payerId, UUID leadAssignmentId, UUID leadProviderId,
			UUID helperProviderId, UUID leadAccountId) {

	}

	private Visit visit(ConfigVersion payBook) {
		return visit(payBook, false);
	}

	private Visit visit(ConfigVersion payBook, boolean withHelper) {
		return visit(payBook, withHelper, "test-cleaner");
	}

	private Visit visit(ConfigVersion payBook, boolean withHelper, String skill) {
		return visit(payBook, withHelper, skill, false);
	}

	private Visit visit(ConfigVersion payBook, boolean withHelper, String skill, boolean oneTimeOrder) {
		UUID payer = UuidV7.next();
		UUID occurrence = oneTimeOrder ? this.data.occurrence(payer, payer, null, START, LENGTH, this.policyKey)
				: this.data.planOccurrence(payer, START, LENGTH, this.policyKey);
		UUID leadAccount = UuidV7.next();
		UUID lead = this.data.provider(leadAccount, "Abebe");
		UUID helper = withHelper ? this.data.provider(UuidV7.next(), "Almaz") : UuidV7.next();
		FulfilmentTestData.Team team = withHelper
				? this.data.team(occurrence, payBook.ref().toString(), payBook.content().hash(), skill, lead, helper)
				: this.data.team(occurrence, payBook.ref().toString(), payBook.content().hash(), skill, lead);
		this.data.confirm(occurrence);
		UUID agreement = MarketScope.call(ETHIOPIA,
				() -> this.context.getBean(com.homeservice.api.scheduling.agreement.AgreementService.class)
					.occurrence(occurrence)
					.agreementId());
		return new Visit(occurrence, agreement, payer, team.leadAssignmentId(), lead, helper, leadAccount);
	}

	private static Actor customer(Visit visit) {
		return Actor.customer(visit.payerId().toString());
	}

	/**
	 * A skip of the plan's visit (the customer cancelling it) requested 20 hours before the start,
	 * inside the policy's 24 hours, and approved by staff.
	 */
	private ChangeRequestView lateSkip(Visit visit) {
		this.clock.fixAt(START.minus(Duration.ofHours(20)));
		ChangeRequestView requested = MarketScope.call(ETHIOPIA, () -> this.changeRequests
			.request(new NewChangeRequest.Skip(visit.occurrenceId()), customer(visit), "customer-app", null));
		this.clock.advance(Duration.ofMinutes(5));
		ChangeRequestView applied = MarketScope.call(ETHIOPIA,
				() -> this.changeRequests.approve(requested.id(), STAFF, "admin-console", null));
		assertThat(applied.status()).isEqualTo(ChangeRequestStatus.APPLIED);
		assertThat(applied.providerCompensated()).isTrue();
		return applied;
	}

	private boolean recordNoAccessAgain(Visit visit) {
		Boolean recorded = MarketScope.call(ETHIOPIA,
				() -> this.transactions.execute(status -> this.lateCancellations.recordNoAccess(visit.occurrenceId())));
		return Boolean.TRUE.equals(recorded);
	}

	/** The lead reports no access 20 minutes after the start, and staff confirm it. */
	private void confirmNoAccess(Visit visit) {
		confirmNoAccess(visit, visit.leadAccountId());
	}

	/** As above, reported by the lead with this account. */
	private void confirmNoAccess(Visit visit, UUID leadAccountId) {
		this.clock.fixAt(START.plus(Duration.ofMinutes(20)));
		reportNoAccess(visit, leadAccountId);
		long version = MarketScope.call(ETHIOPIA, () -> this.staffVisits.get(visit.occurrenceId())).lockVersion();
		MarketScope.call(ETHIOPIA, () -> this.staffVisits.decideNoAccess(visit.occurrenceId(), version,
				NoAccessDecision.CONFIRM, "Customer did not answer", STAFF_USER));
	}

	private void reportNoAccess(Visit visit) {
		reportNoAccess(visit, visit.leadAccountId());
	}

	private void reportNoAccess(Visit visit, UUID leadAccountId) {
		MarketScope.call(ETHIOPIA, () -> this.providerVisits.reportNoAccess(leadAccountId, visit.occurrenceId(),
				NoAccessReason.NO_ONE_HOME, null, null, null, UUID.randomUUID().toString(),
				"/api/v1/provider/visits/" + visit.occurrenceId() + "/no-access-report"));
	}

	private LateCancellationQueries.LateCancellationRow awaitNoAccess(Visit visit) {
		await().atMost(Duration.ofSeconds(30))
			.until(() -> MarketScope.call(ETHIOPIA, () -> this.queries.findNoAccess(visit.occurrenceId())).isPresent());
		await().atMost(Duration.ofSeconds(30))
			.until(() -> this.jdbc
				.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL AND serialized_event LIKE :id")
				.param("id", "%" + visit.occurrenceId() + "%")
				.query(Integer.class)
				.single() == 0);
		return MarketScope.call(ETHIOPIA, () -> this.queries.findNoAccess(visit.occurrenceId())).orElseThrow();
	}

	/** Removes what the listener recorded (its invoice cannot be deleted), to record the request again. */
	private void forget(UUID changeRequestId) {
		this.jdbc.sql("DELETE FROM fulfilment_late_cancellation_shares WHERE late_cancellation_id IN "
				+ "(SELECT id FROM fulfilment_late_cancellations WHERE change_request_id = :id)")
			.param("id", changeRequestId)
			.update();
		this.jdbc.sql("DELETE FROM fulfilment_late_cancellations WHERE change_request_id = :id")
			.param("id", changeRequestId)
			.update();
	}

	/** The recorder with billing or the ledger replaced, as the listener's delivery runs it. */
	private LateCancellations lateCancellations(InvoiceService invoiceService, EarningsService earningsService) {
		return new LateCancellations(this.changeRequests, invoiceService, earningsService,
				this.context.getBean(LateCancellationPay.class), this.queries,
				this.context.getBean(CurrencyDefinitions.class), this.context.getBeanProvider(MeterRegistry.class),
				this.context.getBean(com.homeservice.api.scheduling.agreement.AgreementService.class),
				this.context.getBean(VisitRepository.class), this.context.getBean(NoAccessReportRepository.class),
				this.clock, this.transactionManager);
	}

	private boolean record(LateCancellations recorder, UUID changeRequestId) {
		return MarketScope.call(ETHIOPIA, () -> this.transactions.execute(status -> recorder.record(changeRequestId)));
	}

	/** Runs the refusal as a joined transactional service does: the exception marks the transaction. */
	private <T> T joined(java.util.function.Supplier<T> refusal) {
		return this.transactions.execute(status -> refusal.get());
	}

	private double unsettledCount(String part) {
		MeterRegistry registry = this.context.getBeanProvider(MeterRegistry.class).getIfAvailable();
		assertThat(registry).as("a meter registry").isNotNull();
		Counter counter = registry.find(LateCancellations.UNSETTLED).tag("part", part).counter();
		return (counter != null) ? counter.count() : 0;
	}

	private void awaitRecorded(UUID changeRequestId) {
		await().atMost(Duration.ofSeconds(30))
			.until(() -> MarketScope.call(ETHIOPIA, () -> this.queries.findByChangeRequest(changeRequestId)).isPresent());
		awaitListeners(changeRequestId);
	}

	/** Waits until no event publication about the change request is unfinished. */
	private void awaitListeners(UUID changeRequestId) {
		await().atMost(Duration.ofSeconds(30))
			.until(() -> this.jdbc
				.sql("SELECT count(*) FROM event_publication WHERE completion_date IS NULL AND serialized_event LIKE :id")
				.param("id", "%" + changeRequestId + "%")
				.query(Integer.class)
				.single() == 0);
	}

	private List<LateCancellationQueries.ShareRow> shares(UUID changeRequestId) {
		return MarketScope.call(ETHIOPIA, () -> this.queries.findByChangeRequest(changeRequestId)
			.map(row -> this.queries.shares(row.id()))
			.orElse(List.of()));
	}

	private List<EarningView> earningsOf(UUID providerId) {
		return MarketScope.call(ETHIOPIA, () -> this.earnings.earningsOf(providerId));
	}

	private List<Map<String, Object>> invoicesOf(UUID agreementId) {
		return this.jdbc
			.sql("SELECT id, kind, status, total_amount FROM invoices WHERE agreement_id = :id AND kind = 'ADDITIONAL'"
					+ " ORDER BY id")
			.param("id", agreementId)
			.query()
			.listOfRows();
	}

	/** What the agreement's invoices, void ones excepted, charge for the visit in all. */
	private BigDecimal chargedFor(Visit visit) {
		return this.jdbc.sql("""
				SELECT coalesce(sum(l.amount), 0) FROM invoice_lines l JOIN invoices i ON i.id = l.invoice_id
				WHERE i.agreement_id = :agreement AND l.occurrence_id = :occurrence AND i.status <> 'VOID'""")
			.param("agreement", visit.agreementId())
			.param("occurrence", visit.occurrenceId())
			.query(BigDecimal.class)
			.single();
	}

	private List<Map<String, Object>> linesOf(UUID invoiceId) {
		return this.jdbc.sql("SELECT item, amount, occurrence_id FROM invoice_lines WHERE invoice_id = :id")
			.param("id", invoiceId)
			.query()
			.listOfRows();
	}

	private ConfigVersion publish(String typeName, String key, String json) {
		ConfigType type = this.configTypes.stream()
			.filter(candidate -> candidate.name().equals(typeName))
			.findFirst()
			.orElseThrow();
		ConfigVersion draft = MarketScope.call(ETHIOPIA, () -> this.versions.createDraft(type, key,
				ConfigContent.parse(json), "illustrative values for tests", MAKER));
		MarketScope.run(ETHIOPIA, () -> this.versions.submitForApproval(type, draft.id(), null, MAKER));
		ConfigVersion approved = MarketScope.call(ETHIOPIA, () -> this.versions.approve(type, draft.id(), CHECKER));
		assertThat(approved.status()).isEqualTo(Status.PUBLISHED);
		return approved;
	}

}
