package com.homeservice.api.ledger;

import static com.homeservice.api.ledger.LedgerAccountType.CUSTOMER_RECEIPTS;
import static com.homeservice.api.ledger.LedgerAccountType.PLATFORM_REVENUE;
import static com.homeservice.api.ledger.LedgerAccountType.PROVIDER_PAYABLES_AVAILABLE;
import static com.homeservice.api.ledger.LedgerAccountType.PROVIDER_PAYABLES_PENDING;
import static com.homeservice.api.ledger.LedgerAccountType.TAXES_WITHHELD;
import static com.homeservice.api.ledger.LedgerTestSupport.ETHIOPIA;
import static com.homeservice.api.ledger.LedgerTestSupport.UGANDA;
import static com.homeservice.api.ledger.LedgerTestSupport.messages;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.ledger.persistence.EarningHoldJdbcRepository;
import com.homeservice.api.ledger.persistence.EarningJdbcRepository;
import com.homeservice.api.ledger.persistence.LedgerJdbcRepository;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;
import com.homeservice.api.shared.statemachine.TransitionRejectedException;
import com.homeservice.api.shared.statemachine.TransitionTableTestFactory;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.shared.timers.TimerTarget;
import com.homeservice.api.shared.timers.Timers;

/**
 * Provider earnings against a real database: the transition table run through the service, the
 * ledger postings of each state, provider balances, the hold, idempotency and the database's
 * protection of earning rows.
 */
@IntegrationTest
class EarningsIntegrationTest {

	private static final Actor PAY_RULES = Actor.system("pay-rules");

	private static final Actor PAYOUT_JOB = Actor.system("payout-batch");

	private static final Actor FINANCE = Actor.staff("staff-finance-1");

	/** A system reversal (another module's, through the published service): the only kind apply takes. */
	private static final Actor DISPUTES = Actor.system("test-dispute-settlement");

	private static final String SOURCE = "test-suite";

	@Autowired
	EarningsService earnings;

	@Autowired
	LedgerService ledger;

	@Autowired
	LedgerProperties properties;

	@Autowired
	StatusHistory statusHistory;

	@Autowired
	AuditLog auditLog;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Autowired
	EarningJdbcRepository earningRepository;

	@Autowired
	LedgerJdbcRepository ledgerRepository;

	@Autowired
	LedgerPoster poster;

	@Autowired
	CurrencyDefinitions currencies;

	@Autowired
	EarningHoldJdbcRepository holdRepository;

	@Autowired
	Timers timers;

	@Autowired
	ApplicationEventPublisher events;

	@AfterEach
	void releaseClock() {
		this.clock.useSystemTime();
	}

	/**
	 * The tests generated from the earning table, run through {@link EarningsService}: an allowed
	 * transition stores the new status and posts exactly one ledger transaction for the earning; a
	 * rejected one changes and posts nothing.
	 */
	@TestFactory
	Stream<DynamicNode> everyGeneratedTransitionRunsThroughTheService() {
		return TransitionTableTestFactory.forTable(EarningTransitions.TABLE, EarningTransitionsTests.FIXTURES)
			.executor((from, event, actor, context) -> {
				EarningView earning = earningIn(from, context.availableAt());
				if (context.held()) {
					LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
						this.holdRepository.insertStaffHold(UuidV7.next(), ETHIOPIA, earning.id(), "Held (test)",
								UuidV7.next(), context.now());
						return null;
					});
				}
				int postingsBefore = postings(earning.id()).size();
				this.clock.fixAt(context.now());
				EarningTransitionOutcome outcome;
				try {
					outcome = (event == EarningEvent.REVERSE && actor.type() == ActorType.STAFF)
							// A staff reversal goes through the maker-checker path, never apply: its transition.
							? LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
									() -> this.earnings.transition(ETHIOPIA,
											this.earningRepository.lock(ETHIOPIA, earning.id()).orElseThrow(), event,
											actor, SOURCE, context.reason(), Map.of()))
							: inEthiopia(() -> this.earnings.apply(earning.id(), event, actor, SOURCE, context.reason()));
				}
				catch (TransitionRejectedException rejected) {
					assertThat(postings(earning.id())).as("postings after a rejected transition").hasSize(postingsBefore);
					assertThat(statusOf(earning.id())).as("status after a rejected transition").isEqualTo(from);
					throw rejected;
				}
				assertThat(outcome.earning().status()).isEqualTo(outcome.transition().to());
				assertThat(statusOf(earning.id())).isEqualTo(outcome.transition().to());
				assertThat(postings(earning.id())).as("postings after one transition").hasSize(postingsBefore + 1);
				assertThat(outcome.posting().earningId()).isEqualTo(earning.id());
				return outcome.transition();
			})
			.tests();
	}

	@Test
	void anEarningsNetPayMovesThroughTheProvidersAccountsUntilItIsPaid() {
		UUID provider = UuidV7.next();
		Money receiptsBefore = inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(CUSTOMER_RECEIPTS, "ETB")));
		Money revenueBefore = inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(PLATFORM_REVENUE, "ETB")));

		EarningView earning = record(provider, "1000.00");
		assertThat(earning.status()).isEqualTo(EarningStatus.PENDING);
		assertThat(earning.net()).isEqualTo(etb("1000.00"));
		assertThat(balances(provider)).isEqualTo(balances(provider, "1000.00", "0", "0"));
		assertThat(inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(PLATFORM_REVENUE, "ETB"))))
			.isEqualTo(revenueBefore.minus(etb("1000.00")));

		apply(earning, EarningEvent.RELEASE, PAYOUT_JOB, null);
		assertThat(balances(provider)).isEqualTo(balances(provider, "0", "1000.00", "0"));

		apply(earning, EarningEvent.ADD_TO_PAYOUT, PAYOUT_JOB, null);
		assertThat(balances(provider)).isEqualTo(balances(provider, "0", "0", "1000.00"));

		EarningTransitionOutcome paid = apply(earning, EarningEvent.CONFIRM_PAID, Actor.gateway("fake-gateway"), null);
		assertThat(paid.earning().status()).isEqualTo(EarningStatus.PAID);
		assertThat(balances(provider)).isEqualTo(balances(provider, "0", "0", "0"));
		assertThat(inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(CUSTOMER_RECEIPTS, "ETB"))))
			.isEqualTo(receiptsBefore.minus(etb("1000.00")));

		assertThat(postings(earning.id())).extracting(LedgerTransactionView::postingRule)
			.containsExactly("earning-accrued", "earning-released", "earning-added-to-payout", "earning-paid");
		assertThat(timeline(earning.id())).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("PENDING", "AVAILABLE", "IN_PAYOUT", "PAID");
		assertThat(timeline(earning.id())).extracting(StatusHistoryEntry::event)
			.containsExactly("RECORD", "RELEASE", "ADD_TO_PAYOUT", "CONFIRM_PAID");
	}

	@Test
	void aProvidersAvailableBalanceEqualsTheSumOfTheirEntries() {
		UUID provider = UuidV7.next();
		EarningView first = record(provider, "100.00");
		EarningView second = record(provider, "250.50");
		EarningView third = record(provider, "75.25");
		record(provider, "40.00");
		apply(first, EarningEvent.RELEASE, PAYOUT_JOB, null);
		apply(second, EarningEvent.RELEASE, PAYOUT_JOB, null);
		apply(third, EarningEvent.RELEASE, PAYOUT_JOB, null);
		apply(second, EarningEvent.ADD_TO_PAYOUT, PAYOUT_JOB, null);
		apply(second, EarningEvent.PAYOUT_FAILED, Actor.gateway("fake-gateway"), null);
		apply(third, EarningEvent.ADD_TO_PAYOUT, PAYOUT_JOB, null);

		LedgerAccount available = LedgerAccount.provider(PROVIDER_PAYABLES_AVAILABLE, provider, "ETB");
		Money sumOfEntries = inEthiopia(() -> this.ledger.entries(available)).stream()
			.map(entry -> entry.signedAmount().negate())
			.reduce(etb("0"), Money::plus);
		Money availableEarnings = inEthiopia(() -> this.earnings.earningsOf(provider)).stream()
			.filter(earning -> earning.status() == EarningStatus.AVAILABLE)
			.map(EarningView::net)
			.reduce(etb("0"), Money::plus);

		assertThat(inEthiopia(() -> this.ledger.providerBalances(provider, "ETB")).available())
			.isEqualTo(sumOfEntries)
			.isEqualTo(availableEarnings)
			.isEqualTo(etb("350.50"));
		assertThat(balances(provider)).isEqualTo(balances(provider, "40.00", "350.50", "75.25"));
	}

	@Test
	void anEarningCannotBeReleasedBeforeItsHoldEnds() {
		Instant now = Instant.parse("2026-12-21T09:00:00Z");
		Duration hold = this.properties.policyFor(ETHIOPIA).earningsHoldPeriod();
		this.clock.fixAt(now);
		// Completed in the future relative to the clock, so the hold has not ended whatever its length.
		EarningView earning = inEthiopia(() -> this.earnings.recordEarning(new NewEarning("test:" + UuidV7.next(),
				UuidV7.next(), occurrence(), null, etb("500.00"), now.plusSeconds(60)), PAY_RULES, SOURCE));
		cancelReleaseTimer(earning);
		assertThat(earning.availableAt()).isEqualTo(now.plusSeconds(60).plus(hold));

		assertThatExceptionOfType(TransitionRejectedException.class)
			.isThrownBy(() -> apply(earning, EarningEvent.RELEASE, PAYOUT_JOB, null))
			.satisfies(rejected -> assertThat(rejected.guard()).isEqualTo("hold-period-elapsed-and-not-held"));
		assertThat(statusOf(earning.id())).isEqualTo(EarningStatus.PENDING);
		assertThat(postings(earning.id())).hasSize(1);

		this.clock.fixAt(earning.availableAt());
		assertThat(apply(earning, EarningEvent.RELEASE, PAYOUT_JOB, null).earning().status())
			.isEqualTo(EarningStatus.AVAILABLE);
	}

	@Test
	void recordingTheSameEarningTwiceReturnsTheFirstAndPostsOnce() {
		NewEarning request = new NewEarning("test:" + UuidV7.next(), UuidV7.next(), occurrence(), "pay-rule-v1",
				etb("320.00"), Instant.parse("2026-12-21T08:15:30.123456789Z"));

		EarningView first = inEthiopia(() -> this.earnings.recordEarning(request, PAY_RULES, SOURCE));
		EarningView second = inEthiopia(() -> this.earnings.recordEarning(request, PAY_RULES, SOURCE));
		cancelReleaseTimer(first);

		assertThat(second).isEqualTo(first);
		assertThat(first.payRuleVersion()).isEqualTo("pay-rule-v1");
		assertThat(postings(first.id())).hasSize(1);
		assertThat(balances(request.providerId())).isEqualTo(balances(request.providerId(), "320.00", "0", "0"));
		assertThatExceptionOfType(LedgerIdempotencyConflictException.class)
			.isThrownBy(() -> inEthiopia(() -> this.earnings.recordEarning(new NewEarning(request.sourceKey(),
					request.providerId(), request.reference(), "pay-rule-v1", etb("321.00"), request.workCompletedAt()),
					PAY_RULES, SOURCE)));
		assertThat(balances(request.providerId())).isEqualTo(balances(request.providerId(), "320.00", "0", "0"));
	}

	@Test
	void reversingAnEarningUndoesItsAccrualAndIsAudited() {
		UUID provider = UuidV7.next();
		Money revenueBefore = inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(PLATFORM_REVENUE, "ETB")));
		EarningView earning = record(provider, "600.00");
		apply(earning, EarningEvent.RELEASE, PAYOUT_JOB, null);

		EarningTransitionOutcome reversed = apply(earning, EarningEvent.REVERSE, DISPUTES, "Dispute upheld (test)");

		assertThat(reversed.earning().status()).isEqualTo(EarningStatus.REVERSED);
		assertThat(reversed.posting().postingRule()).isEqualTo("earning-reversed");
		assertThat(reversed.posting().reason()).isEqualTo("Dispute upheld (test)");
		assertThat(balances(provider)).isEqualTo(balances(provider, "0", "0", "0"));
		assertThat(inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(PLATFORM_REVENUE, "ETB"))))
			.isEqualTo(revenueBefore);
		assertThat(timeline(earning.id()).getLast()).satisfies(entry -> {
			assertThat(entry.newStatus()).isEqualTo("REVERSED");
			assertThat(entry.reason()).isEqualTo("Dispute upheld (test)");
			assertThat(entry.actor()).isEqualTo(DISPUTES);
		});
		List<AuditEntry> audit = inEthiopia(
				() -> this.auditLog.entriesFor(ETHIOPIA, EarningTransitions.RECORD_TYPE, earning.id().toString()));
		assertThat(audit).singleElement().satisfies(entry -> {
			assertThat(entry.action()).isEqualTo("ledger.earning.reversed");
			assertThat(entry.actor()).isEqualTo(DISPUTES);
			// IDs and codes only (ledger.yaml, EVENTS AND AUDIT): never an amount or a reason's text.
			assertThat(entry.details()).contains(reversed.posting().id().toString())
				.doesNotContain("600")
				.doesNotContain("Dispute upheld");
		});
	}

	/** A staff reversal needs a second approver, so apply refuses it and writes nothing. */
	@Test
	void applyRefusesAStaffReversal() {
		EarningView earning = record(UuidV7.next(), "90.00");
		int postingsBefore = postings(earning.id()).size();

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> apply(earning, EarningEvent.REVERSE, FINANCE, "Dispute upheld (test)"))
			.withMessageContaining("second approver");

		assertThat(statusOf(earning.id())).isEqualTo(EarningStatus.PENDING);
		assertThat(postings(earning.id())).hasSize(postingsBefore);
	}

	@Test
	void anEarningsTransactionsAreOnlyReversedThroughTheEarning() {
		EarningView earning = record(UuidV7.next(), "80.00");
		LedgerTransactionView accrual = postings(earning.id()).getFirst();

		assertThatExceptionOfType(LedgerReversalNotAllowedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.ledger.reverse(accrual.id(), FINANCE, "Wrong amount")));
		assertThat(postings(earning.id())).hasSize(1);
	}

	@Test
	void concurrentEventsOnOneEarningApplyOnce() {
		UUID provider = UuidV7.next();
		EarningView earning = record(provider, "210.00");
		apply(earning, EarningEvent.RELEASE, PAYOUT_JOB, null);

		List<CompletableFuture<EarningTransitionOutcome>> attempts = List.of(1, 2, 3)
			.stream()
			.map(attempt -> CompletableFuture.supplyAsync(() -> apply(earning, EarningEvent.ADD_TO_PAYOUT, PAYOUT_JOB, null)))
			.toList();
		long succeeded = attempts.stream().filter(attempt -> {
			try {
				attempt.orTimeout(30, TimeUnit.SECONDS).join();
				return true;
			}
			catch (RuntimeException failed) {
				assertThat(failed).hasRootCauseInstanceOf(TransitionRejectedException.class);
				return false;
			}
		}).count();

		assertThat(succeeded).isOne();
		assertThat(balances(provider)).isEqualTo(balances(provider, "0", "0", "210.00"));
		assertThat(postings(earning.id())).hasSize(3);
	}

	@Test
	void earningsAreScopedToTheMarket() {
		EarningView earning = record(UuidV7.next(), "45.00");

		assertThatExceptionOfType(EarningNotFoundException.class)
			.isThrownBy(() -> MarketScope.call(UGANDA, () -> this.earnings.getEarning(earning.id())));
		assertThatExceptionOfType(EarningNotFoundException.class).isThrownBy(() -> MarketScope.call(UGANDA,
				() -> this.earnings.apply(earning.id(), EarningEvent.RELEASE, PAYOUT_JOB, SOURCE, null)));
		assertThatExceptionOfType(MarketScopeRequiredException.class).isThrownBy(() -> this.earnings.recordEarning(
				new NewEarning("test:" + UuidV7.next(), UuidV7.next(), occurrence(), null, etb("1.00"), Instant.parse("2026-12-21T09:00:00Z")),
				PAY_RULES, SOURCE));
		assertThat(statusOf(earning.id())).isEqualTo(EarningStatus.PENDING);
	}

	@Test
	void theDatabaseLetsOnlyAnEarningsStatusChangeAndNeverDeletesIt() {
		EarningView pending = record(UuidV7.next(), "90.00");
		EarningView paid = record(UuidV7.next(), "95.00");
		apply(paid, EarningEvent.RELEASE, PAYOUT_JOB, null);
		apply(paid, EarningEvent.ADD_TO_PAYOUT, PAYOUT_JOB, null);
		apply(paid, EarningEvent.CONFIRM_PAID, FINANCE, null);

		assertRejected("update ledger_earnings set net_amount = 1, gross_amount = 1 where id = :id", pending.id(),
				"only the status of an earning can change");
		assertRejected("update ledger_earnings set provider_id = gen_random_uuid() where id = :id", pending.id(),
				"only the status of an earning can change");
		assertRejected("delete from ledger_earnings where id = :id", pending.id(), "cannot be deleted");
		assertRejected("update ledger_earnings set status = 'AVAILABLE' where id = :id", paid.id(),
				"an earning in status PAID cannot change");
		assertThat(inEthiopia(() -> this.earnings.getEarning(pending.id()))).isEqualTo(pending);
	}

	@Test
	void theDatabaseLetsAnEarningMoveOnlyAlongTheTableWithItsVersionRaisedByOne() {
		EarningView pending = record(UuidV7.next(), "91.00");

		assertRejected("update ledger_earnings set status = 'PAID', version = version + 1 where id = :id", pending.id(),
				"an earning cannot move from PENDING to PAID");
		assertRejected("update ledger_earnings set status = 'IN_PAYOUT', version = version + 1 where id = :id",
				pending.id(), "an earning cannot move from PENDING to IN_PAYOUT");
		assertRejected("update ledger_earnings set status = 'AVAILABLE' where id = :id", pending.id(),
				"a status change must raise the version by one");
		assertRejected("update ledger_earnings set status = 'AVAILABLE', version = version + 2 where id = :id",
				pending.id(), "a status change must raise the version by one");
		assertThat(inEthiopia(() -> this.earnings.getEarning(pending.id()))).isEqualTo(pending);
	}

	/**
	 * A status change that the table allows still needs its ledger transaction in the same database
	 * transaction, and a new earning its accrual: both are checked at commit.
	 */
	@Test
	void theDatabaseRefusesAnEarningChangeOrRecordWithoutItsLedgerTransaction() {
		EarningView pending = record(UuidV7.next(), "92.00");
		UUID unposted = UuidV7.next();

		Throwable changed = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> this.jdbc.sql("update ledger_earnings set status = 'AVAILABLE', version = version + 1 where id = :id")
					.param("id", pending.id())
					.update()));
		Throwable recorded = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> insertEarning(unposted, "92.00", "0", "92.00")));

		assertThat(messages(changed)).contains("earning " + pending.id() + " changed to AVAILABLE without its ledger transaction");
		assertThat(messages(recorded)).contains("earning " + unposted + " was recorded without its accrual in the ledger");
		assertThat(inEthiopia(() -> this.earnings.getEarning(pending.id()))).isEqualTo(pending);
		assertThat(earningRows(unposted)).isZero();
	}

	@Test
	void theDatabaseRefusesToReverseAnEarningsTransactionDirectly() {
		EarningView earning = record(UuidV7.next(), "93.00");
		LedgerTransactionView accrual = postings(earning.id()).getFirst();
		UUID transactionId = UuidV7.next();

		Throwable failure = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> LedgerTestSupport.insertHeader(this.jdbc, transactionId, ETHIOPIA, "ETB", "reversal",
						"manual-test:" + transactionId, null, accrual.id())));

		assertThat(messages(failure)).contains(
				"ledger transaction " + transactionId + " would reverse a transaction of an earning; reverse the earning");
		assertThat(postings(earning.id())).hasSize(1);
	}

	@Test
	void theDatabaseRefusesATransactionInAnotherCurrencyThanItsEarning() {
		EarningView earning = record(UuidV7.next(), "94.00");
		UUID transactionId = UuidV7.next();

		Throwable failure = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> LedgerTestSupport.insertHeader(this.jdbc, transactionId, ETHIOPIA, "UGX", "earning-released",
						"manual-test:" + transactionId, earning.id(), null)));

		assertThat(messages(failure)).contains("ledger transaction " + transactionId + " is not in its earning's currency");
		assertThat(postings(earning.id())).hasSize(1);
	}

	/**
	 * A posting with the right source key committed earlier, by another database transaction,
	 * does not satisfy a later status change: the change must post its own transaction.
	 */
	@Test
	void aPostingCommittedEarlierDoesNotCountForALaterStatusChange() {
		UUID provider = UuidV7.next();
		EarningView earning = record(provider, "96.00");
		UUID preInserted = UuidV7.next();
		UUID pending = accountId(LedgerAccount.provider(PROVIDER_PAYABLES_PENDING, provider, "ETB"));
		UUID available = accountIdCreatedOnce(LedgerAccount.provider(PROVIDER_PAYABLES_AVAILABLE, provider, "ETB"));
		String key = "earning-released:ledger.earning:" + earning.id() + ":" + (earning.version() + 1);
		LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
			LedgerTestSupport.insertHeader(this.jdbc, preInserted, ETHIOPIA, "ETB", "earning-released", key,
					earning.id(), null);
			LedgerTestSupport.insertEntry(this.jdbc, ETHIOPIA, preInserted, 1, pending, "DEBIT", "96.00", "ETB");
			return LedgerTestSupport.insertEntry(this.jdbc, ETHIOPIA, preInserted, 2, available, "CREDIT", "96.00",
					"ETB");
		});

		Throwable changed = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> this.jdbc.sql("update ledger_earnings set status = 'AVAILABLE', version = version + 1 where id = :id")
					.param("id", earning.id())
					.update()));

		assertThat(messages(changed)).contains("earning " + earning.id() + " changed to AVAILABLE without its ledger transaction");
		assertThat(statusOf(earning.id())).isEqualTo(EarningStatus.PENDING);
	}

	@Test
	void theDatabaseRefusesEarningAmountsFinerThanTheCurrency() {
		UUID earningId = UuidV7.next();

		Throwable failure = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> insertEarning(earningId, "10.005", "0.001", "10.004")));

		assertThat(messages(failure)).contains("earning " + earningId + " has amounts with more decimal places");
		assertThat(earningRows(earningId)).isZero();
	}

	/**
	 * A market with a withholding rate (a test value, not a business rule), through a service
	 * built directly with that setting: the accrual has three lines, the tax is owed to the tax
	 * authority, and a reversal gives it back, all accepted by the database's checks.
	 */
	@Test
	void withAWithholdingRateTheAccrualOwesTheTaxAndAReversalGivesItBack() {
		LedgerProperties withholding = new LedgerProperties(Map.of(ETHIOPIA,
				new LedgerProperties.Market(new BigDecimal("0.02"), RoundingMode.HALF_UP, null, null)));
		EarningsService service = new EarningsService(this.earningRepository, this.holdRepository,
				this.ledgerRepository, this.poster, withholding, this.currencies, this.statusHistory, this.auditLog,
				this.timers, this.events, this.clock);
		Instant now = this.clock.instant();
		this.clock.fixAt(now);
		UUID provider = UuidV7.next();
		LedgerAccount taxes = LedgerAccount.platform(TAXES_WITHHELD, "ETB");
		Money taxesBefore = inEthiopia(() -> this.ledger.balance(taxes));
		Money revenueBefore = inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(PLATFORM_REVENUE, "ETB")));

		EarningView earning = LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> service.recordEarning(new NewEarning("test:" + UuidV7.next(), provider, occurrence(), "pay-rule-v1",
						etb("1000.00"), this.clock.instant()), PAY_RULES, SOURCE));
		EarningView small = LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> service.recordEarning(new NewEarning("test:" + UuidV7.next(), provider, occurrence(), "pay-rule-v1",
						etb("99.99"), this.clock.instant()), PAY_RULES, SOURCE));
		cancelReleaseTimer(earning);
		cancelReleaseTimer(small);
		this.clock.fixAt(earning.availableAt());

		assertThat(earning.withheld()).isEqualTo(etb("20.00"));
		assertThat(earning.net()).isEqualTo(etb("980.00"));
		assertThat(small.withheld()).isEqualTo(etb("2.00"));
		assertThat(small.net()).isEqualTo(etb("97.99"));
		assertThat(postings(earning.id()).getFirst().lines()).containsExactly(
				PostingLine.debit(LedgerAccount.platform(PLATFORM_REVENUE, "ETB"), etb("1000.00")),
				PostingLine.credit(LedgerAccount.provider(PROVIDER_PAYABLES_PENDING, provider, "ETB"), etb("980.00")),
				PostingLine.credit(taxes, etb("20.00")));
		assertThat(inEthiopia(() -> this.ledger.balance(taxes))).isEqualTo(taxesBefore.plus(etb("22.00")));
		assertThat(balances(provider)).isEqualTo(balances(provider, "1077.99", "0", "0"));

		LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> service.apply(earning.id(), EarningEvent.RELEASE, PAYOUT_JOB, SOURCE, null));
		EarningTransitionOutcome reversed = LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> service.apply(earning.id(), EarningEvent.REVERSE, DISPUTES, SOURCE, "Dispute upheld (test)"));

		assertThat(reversed.posting().lines()).containsExactly(
				PostingLine.debit(LedgerAccount.provider(PROVIDER_PAYABLES_AVAILABLE, provider, "ETB"), etb("980.00")),
				PostingLine.debit(taxes, etb("20.00")),
				PostingLine.credit(LedgerAccount.platform(PLATFORM_REVENUE, "ETB"), etb("1000.00")));
		assertThat(inEthiopia(() -> this.ledger.balance(taxes))).isEqualTo(taxesBefore.plus(etb("2.00")));
		assertThat(balances(provider)).isEqualTo(balances(provider, "97.99", "0", "0"));
		assertThat(inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(PLATFORM_REVENUE, "ETB"))))
			.isEqualTo(revenueBefore.minus(etb("99.99")));
	}

	@Test
	void untilTheOwnerDecidesNothingIsWithheldFromAnEarning() {
		// Every market uses the illustrative policy until the owner decides: nothing is withheld.
		EarningView earning = record(UuidV7.next(), "1000.00");

		assertThat(this.properties.policyFor(ETHIOPIA)).isEqualTo(LedgerPolicy.ILLUSTRATIVE);
		assertThat(earning.withheld()).isEqualTo(etb("0"));
		assertThat(earning.net()).isEqualTo(earning.gross());
	}

	private void assertRejected(String sql, UUID id, String message) {
		Throwable failure = catchThrowable(() -> this.jdbc.sql(sql).param("id", id).update());
		assertThat(failure).isInstanceOf(DataAccessException.class);
		assertThat(messages(failure)).contains(message);
	}

	/** Inserts an earning row directly, as a bug or a manual change might, without its accrual. */
	private int insertEarning(UUID id, String gross, String withheld, String net) {
		OffsetDateTime at = OffsetDateTime.parse("2026-12-20T10:00:00Z");
		return this.jdbc.sql("""
				insert into ledger_earnings (id, market_id, source_key, provider_id, reference_type, reference_id,
				  status, currency, gross_amount, withheld_amount, net_amount, work_completed_at, available_at,
				  version, created_at, updated_at)
				values (:id, :marketId, :sourceKey, :providerId, 'scheduling.occurrence', :referenceId,
				  'PENDING', 'ETB', :gross, :withheld, :net, :at, :at, 0, :at, :at)""")
			.param("id", id)
			.param("marketId", ETHIOPIA)
			.param("sourceKey", "manual-test:" + id)
			.param("providerId", UuidV7.next())
			.param("referenceId", UuidV7.next())
			.param("gross", new BigDecimal(gross))
			.param("withheld", new BigDecimal(withheld))
			.param("net", new BigDecimal(net))
			.param("at", at)
			.update();
	}

	private UUID accountId(LedgerAccount account) {
		return this.jdbc.sql("""
				select id from ledger_accounts
				where market_id = :marketId and account_type = :type and currency = :currency and holder_id = :holderId""")
			.param("marketId", ETHIOPIA)
			.param("type", account.type().name())
			.param("currency", account.currency())
			.param("holderId", account.providerId())
			.query((rs, rowNum) -> rs.getObject("id", UUID.class))
			.single();
	}

	/** An account that has no entries yet, created through the ledger's own repository. */
	private UUID accountIdCreatedOnce(LedgerAccount account) {
		return LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> this.ledgerRepository.accountId(ETHIOPIA, account, this.clock.instant()));
	}

	private long earningRows(UUID id) {
		return this.jdbc.sql("select count(*) from ledger_earnings where id = :id")
			.param("id", id)
			.query(Long.class)
			.single();
	}

	/** An earning in {@code state}, reached through the service, whose hold ends at {@code availableAt}. */
	private EarningView earningIn(EarningStatus state, Instant availableAt) {
		Duration hold = this.properties.policyFor(ETHIOPIA).earningsHoldPeriod();
		// Recorded before its release timer is due, which is cancelled, so only the test moves it.
		this.clock.fixAt(availableAt.minus(hold));
		EarningView earning = inEthiopia(() -> this.earnings.recordEarning(new NewEarning("test:" + UuidV7.next(),
				UuidV7.next(), occurrence(), null, etb("100.00"), availableAt.minus(hold)), PAY_RULES, SOURCE));
		cancelReleaseTimer(earning);
		this.clock.fixAt(availableAt);
		List<EarningEvent> path = switch (state) {
			case PENDING -> List.of();
			case AVAILABLE -> List.of(EarningEvent.RELEASE);
			case IN_PAYOUT -> List.of(EarningEvent.RELEASE, EarningEvent.ADD_TO_PAYOUT);
			case PAID -> List.of(EarningEvent.RELEASE, EarningEvent.ADD_TO_PAYOUT, EarningEvent.CONFIRM_PAID);
			case REVERSED -> List.of(EarningEvent.REVERSE);
		};
		for (EarningEvent event : path) {
			apply(earning, event, (event == EarningEvent.REVERSE) ? DISPUTES : FINANCE, EarningTransitionsTests.REASON);
		}
		assertThat(statusOf(earning.id())).isEqualTo(state);
		return earning;
	}

	/**
	 * An earning completed now, whose release timer is cancelled so that only the test moves it, with
	 * the clock then moved on to its {@code availableAt}.
	 */
	private EarningView record(UUID provider, String gross) {
		Instant now = this.clock.instant();
		this.clock.fixAt(now);
		EarningView earning = inEthiopia(() -> this.earnings.recordEarning(new NewEarning("test:" + UuidV7.next(),
				provider, occurrence(), "pay-rule-v1", etb(gross), now), PAY_RULES, SOURCE));
		cancelReleaseTimer(earning);
		this.clock.fixAt(earning.availableAt());
		return earning;
	}

	private void cancelReleaseTimer(EarningView earning) {
		LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> this.timers.cancel(TimerTarget.of(EarningTransitions.RECORD_TYPE, earning.id()),
						EarningsService.RELEASE_ACTION));
	}

	private EarningTransitionOutcome apply(EarningView earning, EarningEvent event, Actor actor, String reason) {
		return inEthiopia(() -> this.earnings.apply(earning.id(), event, actor, SOURCE, reason));
	}

	private EarningStatus statusOf(UUID earningId) {
		return inEthiopia(() -> this.earnings.getEarning(earningId)).status();
	}

	private List<LedgerTransactionView> postings(UUID earningId) {
		return inEthiopia(() -> this.earnings.postingsOf(earningId));
	}

	private List<StatusHistoryEntry> timeline(UUID earningId) {
		return inEthiopia(() -> this.statusHistory.timeline(ETHIOPIA, EarningTransitions.RECORD_TYPE, earningId));
	}

	private ProviderBalancesView balances(UUID provider) {
		return inEthiopia(() -> this.ledger.providerBalances(provider, "ETB"));
	}

	private static ProviderBalancesView balances(UUID provider, String pending, String available, String inPayout) {
		return new ProviderBalancesView(provider, "ETB", etb(pending), etb(available), etb(inPayout), etb("0"));
	}

	private static LedgerReference occurrence() {
		return LedgerReference.of("scheduling.occurrence", UuidV7.next());
	}

	private static <T> T inEthiopia(Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, work);
	}

	private static Money etb(String amount) {
		return Money.of(amount, "ETB");
	}

}
