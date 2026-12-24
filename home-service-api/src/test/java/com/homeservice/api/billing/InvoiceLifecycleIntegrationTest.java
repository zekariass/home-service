package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.ETHIOPIA;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.billing.persistence.InvoiceEntity;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Transition;
import com.homeservice.api.shared.statemachine.TransitionResult;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;

/**
 * Every row, guard and disallowed actor of the invoice table, and every (status, event) pair
 * without a row, run through {@link InvoiceService} against a real invoice: status, history and
 * side effects commit together.
 */
@IntegrationTest
class InvoiceLifecycleIntegrationTest {

	static final Instant NOW = Instant.parse("2028-11-06T07:00:00Z");

	static final String SOURCE = "test";

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	StatusHistory history;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	TestClock clock;

	BillingFixtures fixtures;

	@Nullable AgreementView order;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new BillingFixtures(this.agreements, this.jdbc);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@TestFactory
	Stream<DynamicNode> theInvoiceTable() {
		return TransitionTableTestFactory.forTable(InvoiceLifecycle.TABLE, new InvoiceFixtures())
			.executor((from, event, actor, context) -> {
				InvoiceView invoice = invoiceIn(from);

				TransitionResult<InvoiceStatus, InvoiceEvent> result = inTransaction(() -> {
					InvoiceEntity entity = this.invoices.locked(invoice.id());
					return (event == InvoiceEvent.ISSUE) ? this.invoices.issueDraft(entity, null, actor, SOURCE)
							: this.invoices.apply(entity, event, actor, SOURCE, null, context);
				});

				InvoiceView after = inEthiopia(() -> this.invoices.get(invoice.id()));
				assertThat(after.status()).isEqualTo(result.to());
				assertThat(lastEntry(invoice.id()).newStatus()).isEqualTo(result.to().name());
				if (event == InvoiceEvent.ISSUE) {
					assertThat(after.number()).isNotNull();
					assertThat(scheduledTimers(invoice.id())).isEqualTo(4);
				}
				if (result.sideEffects().contains(InvoiceLifecycle.CANCEL_PAYMENT_TIMERS)) {
					// After commit (InvoiceTimerCancellation).
					await().atMost(Duration.ofSeconds(20)).until(() -> scheduledTimers(invoice.id()) == 0);
				}
				return result;
			})
			.tests();
	}

	static final class InvoiceFixtures
			implements TransitionTableTestFactory.Fixtures<InvoiceStatus, InvoiceEvent, InvoiceLifecycle.Context> {

		@Override
		public InvoiceLifecycle.Context passingContext(
				Transition<InvoiceStatus, InvoiceEvent, InvoiceLifecycle.Context> row) {
			if (!row.isGuarded()) {
				return InvoiceLifecycle.Context.NONE;
			}
			return switch (row.guard().name()) {
				case "balance-remaining" -> new InvoiceLifecycle.Context(false, true);
				case "settled-with-payment" -> new InvoiceLifecycle.Context(true, true);
				case "settled-by-credit-alone" -> new InvoiceLifecycle.Context(true, false);
				default -> throw new IllegalArgumentException("Unknown guard " + row.guard().name());
			};
		}

		@Override
		public Optional<InvoiceLifecycle.Context> failingContext(
				Transition<InvoiceStatus, InvoiceEvent, InvoiceLifecycle.Context> row) {
			return Optional.of(switch (row.guard().name()) {
				case "balance-remaining" -> new InvoiceLifecycle.Context(true, true);
				case "settled-with-payment" -> new InvoiceLifecycle.Context(true, false);
				case "settled-by-credit-alone" -> new InvoiceLifecycle.Context(true, true);
				default -> throw new IllegalArgumentException("Unknown guard " + row.guard().name());
			});
		}

		@Override
		public InvoiceLifecycle.Context anyContext(InvoiceStatus state, InvoiceEvent event) {
			return new InvoiceLifecycle.Context(true, true);
		}

	}

	/** A fresh invoice in {@code status}: a draft, issued, or forced on from there. */
	private InvoiceView invoiceIn(InvoiceStatus status) {
		if (this.order == null) {
			this.order = this.fixtures.oneTimeOrder(LocalDate.of(2028, 11, 20), PAYER);
		}
		UUID agreementId = this.order.id();
		InvoiceView draft = inEthiopia(() -> this.invoices.createDraft(agreementId,
				List.of(NewInvoiceLine.of(InvoiceItem.OVERTIME, Money.of("200.00", "ETB"))), STAFF, SOURCE));
		if (status == InvoiceStatus.DRAFT) {
			return draft;
		}
		if (status == InvoiceStatus.VOID) {
			force(draft.id(), InvoiceStatus.DRAFT, status);
			return draft;
		}
		InvoiceView issued = inEthiopia(() -> this.invoices.issue(draft.id(), STAFF, SOURCE));
		force(issued.id(), InvoiceStatus.ISSUED, status);
		return issued;
	}

	/**
	 * Puts an invoice in a status the way earlier transitions would have left it: the status column
	 * and a history row continuing its timeline (test setup only).
	 */
	private void force(UUID invoiceId, InvoiceStatus current, InvoiceStatus target) {
		if (current == target) {
			return;
		}
		this.jdbc.sql("UPDATE invoices SET status = :status WHERE id = :id AND market_id = :marketId")
			.param("status", target.name())
			.param("id", invoiceId)
			.param("marketId", ETHIOPIA)
			.update();
		inTransaction(() -> this.history.recordTransition(new StatusChange(BillingRecords.INVOICE, invoiceId, ETHIOPIA,
				current.name(), target.name(), "TEST_SETUP", STAFF, SOURCE, "test setup", this.clock.instant())));
	}

	private StatusHistoryEntry lastEntry(UUID invoiceId) {
		return inEthiopia(() -> this.history.timeline(ETHIOPIA, BillingRecords.INVOICE, invoiceId)).getLast();
	}

	private long scheduledTimers(UUID invoiceId) {
		return this.jdbc.sql("SELECT count(*) FROM shared_timer WHERE target_id = :id AND status = 'SCHEDULED'")
			.param("id", invoiceId)
			.query(Long.class)
			.single();
	}

	private <T> T inTransaction(Supplier<T> work) {
		TransactionTemplate transaction = new TransactionTemplate(this.transactionManager);
		return inEthiopia(() -> transaction.execute(status -> work.get()));
	}

}
