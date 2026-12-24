package com.homeservice.api.phase0;

import static com.homeservice.api.ledger.LedgerAccountType.CUSTOMER_RECEIPTS;
import static com.homeservice.api.ledger.LedgerAccountType.PLATFORM_REVENUE;
import static com.homeservice.api.phase0.Phase0Fixtures.CUSTOMER;
import static com.homeservice.api.phase0.Phase0Fixtures.TIMEOUT;
import static com.homeservice.api.phase0.Phase0Fixtures.VISIT_PRICE;
import static com.homeservice.api.phase0.Phase0Fixtures.WALLET;
import static com.homeservice.api.phase0.Phase0Fixtures.assertBalanced;
import static com.homeservice.api.phase0.Phase0Fixtures.assertEntries;
import static com.homeservice.api.phase0.Phase0Fixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.billing.BillingService;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceStatus;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.billing.PaymentAllocationView;
import com.homeservice.api.billing.PaymentAttemptStatus;
import com.homeservice.api.billing.PaymentAttemptView;
import com.homeservice.api.billing.PaymentIntentStatus;
import com.homeservice.api.billing.PaymentIntentView;
import com.homeservice.api.billing.PaymentService;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.ledger.LedgerAccount;
import com.homeservice.api.ledger.LedgerService;
import com.homeservice.api.ledger.LedgerTransactionView;
import com.homeservice.api.ledger.PostingLine;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementStatus;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

/**
 * Phase 0 exit criterion 5 (Plan §4): "A payment through the fake gateway, including its webhook,
 * moves an invoice to paid exactly once, even when the webhook is delivered twice."
 * <p>
 * The invoice is the first invoice of a one-time order, issued by its billing schedule. The payer
 * raises a payment intent for it and starts an attempt with the fake gateway, completes the payment
 * at the gateway, and the gateway's signed webhooks reach the real HTTP endpoint
 * ({@code POST /api/v1/payments/webhooks/fake/ET}): twice, out of order and concurrently. From there
 * the real inbox, handler, server-side verification, allocation listener and billing's agreement
 * activation run. Each delivery is answered 2xx, and the end state is the same as for one delivery:
 * the invoice moved to PAID once, one allocation, one {@code payment-received} ledger transaction
 * (balanced), the agreement confirmed once.
 * <p>
 * The recorded webhook scenarios of P0.28 ({@code WebhookScenarioReplayIntegrationTest}) cover
 * each delivery pattern on its own against an additional-charge invoice; this test runs the
 * pattern on the agreement's own first invoice, end to end.
 */
@IntegrationTest
class WebhookPaysInvoiceOnceExitCriterionIntegrationTest {

	static final Instant NOW = Instant.parse("2033-03-07T06:00:00Z");

	static final LocalDate VISIT_DAY = LocalDate.of(2033, 3, 17);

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
	FakePaymentGateway gateway;

	@Autowired
	LedgerService ledger;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	@RegisterExtension
	final TestOutcome outcome = new TestOutcome();

	Phase0Fixtures fixtures;

	AgreementView order;

	InvoiceView invoice;

	PaymentIntentView intent;

	PaymentAttemptView attempt;

	@BeforeEach
	void anIssuedFirstInvoiceWithAPendingAttempt() {
		this.clock.fixAt(NOW);
		this.fixtures = new Phase0Fixtures(this.agreements, this.payments, this.gateway, this.ledger, this.jdbc,
				this.clock, this.port);
		this.order = this.fixtures.oneTimeOrder(VISIT_DAY, VISIT_PRICE);
		inEthiopia(() -> this.billing.startBilling(this.order.id(), "customer-app"));
		this.invoice = inEthiopia(() -> this.invoices.findByAgreement(this.order.id())).getFirst();
		assertThat(this.invoice.status()).isEqualTo(InvoiceStatus.ISSUED);

		this.intent = inEthiopia(() -> this.payments.createIntent(List.of(this.invoice.id()), CUSTOMER, "customer-app"));
		this.fixtures.trackIntent(this.intent.id());
		assertThat(this.intent.amount()).isEqualTo(VISIT_PRICE);
		this.attempt = inEthiopia(() -> this.payments.startAttempt(this.intent.id(), WALLET,
				"phase0-" + UuidV7.next(), CUSTOMER, "customer-app"));
		assertThat(this.attempt.status()).isEqualTo(PaymentAttemptStatus.PENDING);
		assertThat(this.attempt.gateway()).isEqualTo(FakePaymentGateway.ID);
	}

	@AfterEach
	void cleanUp() {
		this.fixtures.deleteCreated(this.outcome.failed());
		this.clock.useSystemTime();
	}

	@Test
	void aSuccessWebhookDeliveredTwiceAndOutOfOrderPaysTheInvoiceOnce() {
		// The gateway's earlier event (still pending), signed now but sent late.
		String pendingId = "evt_phase0_" + UuidV7.next();
		String pending = this.fixtures.webhookBody(pendingId, "payment.pending", this.attempt.id());
		this.clock.advance(Duration.ofMinutes(2));
		// The customer completes the payment at the gateway, which then reports success.
		this.gateway.complete(this.attempt.id());
		String successId = "evt_phase0_" + UuidV7.next();
		String success = this.fixtures.webhookBody(successId, "payment.succeeded", this.attempt.id());

		// First delivery of the success event.
		assertThat(this.fixtures.deliverWebhook(success, this.clock.instant())).isEqualTo(204);
		this.fixtures.awaitQuiet();
		assertPaidOnce();

		// Out of order: the older pending event arrives after the success.
		assertThat(this.fixtures.deliverWebhook(pending, this.clock.instant())).isEqualTo(204);
		this.fixtures.awaitQuiet();
		// The gateway redelivers the success event (same event ID), as gateways do without a timely 2xx.
		this.clock.advance(Duration.ofMinutes(1));
		assertThat(this.fixtures.deliverWebhook(success, this.clock.instant())).isEqualTo(204);
		this.fixtures.awaitQuiet();

		// The second delivery was absorbed by the inbox: stored once, processed once.
		assertThat(this.fixtures.storedWebhooks(successId)).isEqualTo(1);
		assertThat(this.fixtures.storedWebhooks(pendingId)).isEqualTo(1);
		assertPaidOnce();
	}

	@Test
	void aSuccessWebhookDeliveredTwiceAtOnceStillPaysTheInvoiceOnce() throws Exception {
		this.gateway.complete(this.attempt.id());
		String successId = "evt_phase0_" + UuidV7.next();
		String success = this.fixtures.webhookBody(successId, "payment.succeeded", this.attempt.id());
		Instant signedAt = this.clock.instant();

		int deliveries = 2;
		CountDownLatch start = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(deliveries);
		try {
			List<Future<Integer>> statuses = new ArrayList<>();
			for (int i = 0; i < deliveries; i++) {
				statuses.add(executor.submit(() -> {
					start.await();
					return this.fixtures.deliverWebhook(success, signedAt);
				}));
			}
			start.countDown();
			for (Future<Integer> status : statuses) {
				assertThat(status.get(30, TimeUnit.SECONDS)).as("HTTP status of a delivery").isBetween(200, 299);
			}
		}
		finally {
			executor.shutdownNow();
		}
		this.fixtures.awaitQuiet();

		assertThat(this.fixtures.storedWebhooks(successId)).isEqualTo(1);
		assertPaidOnce();
	}

	/**
	 * The end state of one successful payment: whatever was delivered how often, the attempt
	 * succeeded once, the intent was allocated once, the invoice moved to PAID once, with one
	 * allocation and one balanced {@code payment-received} transaction, and billing confirmed the
	 * agreement's first payment once. The counts of transitions are read only after every listener
	 * about the payment, the invoice and the agreement has finished, so a late duplicate would
	 * already show.
	 */
	private void assertPaidOnce() {
		// Billing confirms the agreement's first payment after the payment commits.
		await().alias("the agreement is confirmed (ACTIVE)")
			.atMost(TIMEOUT)
			.until(() -> inEthiopia(() -> this.agreements.get(this.order.id())).status() == AgreementStatus.ACTIVE);
		// Then every listener of the invoice and the agreement (timer cancellation, activation,
		// billing catch-up) has finished before the history is counted.
		this.fixtures.awaitQuiet();

		PaymentAttemptView succeeded = inEthiopia(() -> this.payments.getAttempt(this.attempt.id()));
		assertThat(succeeded.status()).isEqualTo(PaymentAttemptStatus.SUCCEEDED);
		assertThat(succeeded.confirmedAt()).isNotNull();
		PaymentIntentView allocated = inEthiopia(() -> this.payments.get(this.intent.id()));
		assertThat(allocated.status()).isEqualTo(PaymentIntentStatus.ALLOCATED);
		assertThat(allocated.paidAttemptId()).isEqualTo(this.attempt.id());

		InvoiceView paid = inEthiopia(() -> this.invoices.get(this.invoice.id()));
		assertThat(paid.status()).isEqualTo(InvoiceStatus.PAID);
		assertThat(paid.paid()).isEqualTo(VISIT_PRICE);
		assertThat(paid.balance()).isEqualTo(Money.zero("ETB"));
		List<StatusHistoryEntry> invoiceHistory = inEthiopia(() -> this.invoices.history(this.invoice.id()));
		assertThat(invoiceHistory).filteredOn(entry -> entry.newStatus().equals(InvoiceStatus.PAID.name()))
			.as("transitions to PAID")
			.hasSize(1);

		List<PaymentAllocationView> allocations = inEthiopia(() -> this.invoices.allocations(this.invoice.id()));
		assertThat(allocations).singleElement().satisfies(allocation -> {
			assertThat(allocation.paymentId()).isEqualTo(this.attempt.id());
			assertThat(allocation.amount()).isEqualTo(VISIT_PRICE);
		});

		List<LedgerTransactionView> postings = this.fixtures.ledgerTransactionsOfPayment(this.attempt.id());
		assertThat(postings).singleElement().satisfies(posting -> {
			assertThat(posting.postingRule()).isEqualTo("payment-received");
			assertThat(posting.currency()).isEqualTo("ETB");
			assertBalanced(posting);
			assertEntries(posting, PostingLine.debit(LedgerAccount.platform(CUSTOMER_RECEIPTS, "ETB"), VISIT_PRICE),
					PostingLine.credit(LedgerAccount.platform(PLATFORM_REVENUE, "ETB"), VISIT_PRICE));
		});

		// The agreement was confirmed once.
		List<StatusHistoryEntry> agreementHistory = inEthiopia(() -> this.agreements.history(this.order.id()));
		assertThat(agreementHistory).filteredOn(entry -> entry.newStatus().equals(AgreementStatus.ACTIVE.name()))
			.as("transitions to ACTIVE")
			.hasSize(1);
	}

}
