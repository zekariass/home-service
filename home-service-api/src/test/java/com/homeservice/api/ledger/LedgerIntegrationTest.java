package com.homeservice.api.ledger;

import static com.homeservice.api.ledger.LedgerAccountType.CUSTOMER_RECEIPTS;
import static com.homeservice.api.ledger.LedgerAccountType.GATEWAY_FEES;
import static com.homeservice.api.ledger.LedgerAccountType.PLATFORM_REVENUE;
import static com.homeservice.api.ledger.LedgerAccountType.REFUNDS;
import static com.homeservice.api.ledger.LedgerAccountType.TIPS_PAYABLE;
import static com.homeservice.api.ledger.LedgerTestSupport.ETHIOPIA;
import static com.homeservice.api.ledger.LedgerTestSupport.UGANDA;
import static com.homeservice.api.ledger.LedgerTestSupport.messages;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The ledger against a real database: posting rules, idempotency, reversals, balance queries and
 * the database's own balance and immutability checks.
 */
@IntegrationTest
class LedgerIntegrationTest {

	private static final Actor GATEWAY = Actor.gateway("fake-gateway");

	private static final Actor FINANCE = Actor.staff("staff-finance-1");

	private static final LedgerAccount RECEIPTS = LedgerAccount.platform(CUSTOMER_RECEIPTS, "ETB");

	private static final LedgerAccount REVENUE = LedgerAccount.platform(PLATFORM_REVENUE, "ETB");

	@Autowired
	LedgerService ledger;

	@Autowired
	AuditLog auditLog;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	PlatformTransactionManager transactionManager;

	@Test
	void aPaymentPostsOneBalancedTransactionThatMovesBothAccounts() {
		Money receiptsBefore = inEthiopia(() -> this.ledger.balance(RECEIPTS));
		Money revenueBefore = inEthiopia(() -> this.ledger.balance(REVENUE));
		LedgerReference payment = payment();

		LedgerTransactionView posted = inEthiopia(
				() -> this.ledger.recordPaymentReceived(payment, etb("1250.00"), GATEWAY));

		assertThat(posted.postingRule()).isEqualTo("payment-received");
		assertThat(posted.reference()).isEqualTo(payment);
		assertThat(posted.actor()).isEqualTo(GATEWAY);
		assertThat(posted.lines()).containsExactly(PostingLine.debit(RECEIPTS, etb("1250.00")),
				PostingLine.credit(REVENUE, etb("1250.00")));
		assertThat(inEthiopia(() -> this.ledger.balance(RECEIPTS))).isEqualTo(receiptsBefore.plus(etb("1250.00")));
		assertThat(inEthiopia(() -> this.ledger.balance(REVENUE))).isEqualTo(revenueBefore.plus(etb("1250.00")));
		assertThat(inEthiopia(() -> this.ledger.getTransaction(posted.id()))).isEqualTo(posted);
	}

	@Test
	void gatewayFeesRefundsAndTipsMoveTheirAccounts() {
		UUID provider = UuidV7.next();
		Money feesBefore = inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(GATEWAY_FEES, "ETB")));
		Money refundsBefore = inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(REFUNDS, "ETB")));
		Money receiptsBefore = inEthiopia(() -> this.ledger.balance(RECEIPTS));

		inEthiopia(() -> this.ledger.recordGatewayFee(payment(), etb("18.75"), GATEWAY));
		inEthiopia(() -> this.ledger.recordRefund(LedgerReference.of("billing.refund", UuidV7.next()), etb("300.00"),
				FINANCE));
		inEthiopia(() -> this.ledger.recordTip(payment(), provider, etb("50.00"), GATEWAY));

		assertThat(inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(GATEWAY_FEES, "ETB"))))
			.isEqualTo(feesBefore.plus(etb("18.75")));
		assertThat(inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(REFUNDS, "ETB"))))
			.isEqualTo(refundsBefore.plus(etb("300.00")));
		assertThat(inEthiopia(() -> this.ledger.balance(RECEIPTS)))
			.isEqualTo(receiptsBefore.minus(etb("18.75")).minus(etb("300.00")).plus(etb("50.00")));
		assertThat(inEthiopia(() -> this.ledger.providerBalances(provider, "ETB")))
			.isEqualTo(new ProviderBalancesView(provider, "ETB", etb("0"), etb("0"), etb("0"), etb("50.00")));
		assertThat(inEthiopia(() -> this.ledger.balance(LedgerAccount.provider(TIPS_PAYABLE, provider, "ETB"))))
			.isEqualTo(etb("50.00"));
	}

	@Test
	void postingTheSameBusinessEventTwiceCreatesOneTransaction() {
		LedgerReference payment = payment();
		Money receiptsBefore = inEthiopia(() -> this.ledger.balance(RECEIPTS));

		LedgerTransactionView first = inEthiopia(() -> this.ledger.recordPaymentReceived(payment, etb("400.00"), GATEWAY));
		LedgerTransactionView second = inEthiopia(
				() -> this.ledger.recordPaymentReceived(payment, etb("400.00"), Actor.system("webhook-retry")));

		assertThat(second).isEqualTo(first);
		assertThat(transactionCount(first.sourceKey())).isOne();
		assertThat(inEthiopia(() -> this.ledger.balance(RECEIPTS))).isEqualTo(receiptsBefore.plus(etb("400.00")));
	}

	@Test
	void theSameBusinessEventWithOtherContentIsAConflictAndWritesNothing() {
		LedgerReference payment = payment();
		LedgerTransactionView first = inEthiopia(() -> this.ledger.recordPaymentReceived(payment, etb("400.00"), GATEWAY));
		Money receiptsBefore = inEthiopia(() -> this.ledger.balance(RECEIPTS));

		assertThatExceptionOfType(LedgerIdempotencyConflictException.class)
			.isThrownBy(() -> inEthiopia(() -> this.ledger.recordPaymentReceived(payment, etb("401.00"), GATEWAY)))
			.satisfies(conflict -> assertThat(conflict.sourceKey()).isEqualTo(first.sourceKey()));
		assertThat(transactionCount(first.sourceKey())).isOne();
		assertThat(inEthiopia(() -> this.ledger.balance(RECEIPTS))).isEqualTo(receiptsBefore);
	}

	@Test
	void concurrentPostingsOfTheSameEventCreateOneTransaction() throws Exception {
		LedgerReference payment = payment();

		List<CompletableFuture<LedgerTransactionView>> postings = List.of(1, 2, 3, 4)
			.stream()
			.map(attempt -> CompletableFuture.supplyAsync(
					() -> inEthiopia(() -> this.ledger.recordPaymentReceived(payment, etb("99.99"), GATEWAY))))
			.toList();

		List<UUID> ids = postings.stream().map(future -> future.orTimeout(30, TimeUnit.SECONDS).join().id()).toList();
		assertThat(ids).containsOnly(ids.getFirst());
		assertThat(transactionCount("payment-received:billing.payment:" + payment.id())).isOne();
	}

	@Test
	void anAmountFinerThanTheCurrencyIsRefusedAndNothingIsWritten() {
		LedgerReference payment = payment();

		assertThatExceptionOfType(ArithmeticException.class)
			.isThrownBy(() -> inEthiopia(() -> this.ledger.recordPaymentReceived(payment, etb("10.005"), GATEWAY)));
		assertThatExceptionOfType(ArithmeticException.class).isThrownBy(() -> MarketScope.call(UGANDA,
				() -> this.ledger.recordPaymentReceived(payment, Money.of("85000.5", "UGX"), GATEWAY)));
		assertThat(transactionCount("payment-received:billing.payment:" + payment.id())).isZero();
	}

	@Test
	void whenTheBusinessTransactionFailsItsLedgerEntriesRollBackWithIt() {
		LedgerReference payment = payment();
		Money receiptsBefore = inEthiopia(() -> this.ledger.balance(RECEIPTS));

		assertThatThrownBy(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
			this.ledger.recordPaymentReceived(payment, etb("75.00"), GATEWAY);
			throw new IllegalStateException("the order update failed");
		})).hasMessage("the order update failed");
		assertThat(transactionCount("payment-received:billing.payment:" + payment.id())).isZero();
		assertThat(inEthiopia(() -> this.ledger.balance(RECEIPTS))).isEqualTo(receiptsBefore);
	}

	@Test
	void aReversalCancelsTheOriginalWhichStaysUnchangedAndIsAuditedOnce() {
		LedgerReference refund = LedgerReference.of("billing.refund", UuidV7.next());
		Money refundsBefore = inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(REFUNDS, "ETB")));
		Money receiptsBefore = inEthiopia(() -> this.ledger.balance(RECEIPTS));
		LedgerTransactionView original = inEthiopia(() -> this.ledger.recordRefund(refund, etb("300.00"), FINANCE));

		LedgerTransactionView reversal = inEthiopia(
				() -> this.ledger.reverse(original.id(), FINANCE, "Refund posted to the wrong order"));
		LedgerTransactionView again = inEthiopia(
				() -> this.ledger.reverse(original.id(), FINANCE, "Refund posted to the wrong order"));

		assertThat(reversal.reversesTransactionId()).isEqualTo(original.id());
		assertThat(reversal.postingRule()).isEqualTo("reversal");
		assertThat(reversal.reason()).isEqualTo("Refund posted to the wrong order");
		assertThat(reversal.lines()).containsExactlyElementsOf(original.lines().stream().map(PostingLine::reversed).toList());
		assertThat(again).isEqualTo(reversal);
		assertThat(inEthiopia(() -> this.ledger.getTransaction(original.id()))).isEqualTo(original);
		assertThat(inEthiopia(() -> this.ledger.balance(LedgerAccount.platform(REFUNDS, "ETB")))).isEqualTo(refundsBefore);
		assertThat(inEthiopia(() -> this.ledger.balance(RECEIPTS))).isEqualTo(receiptsBefore);
		List<AuditEntry> audit = inEthiopia(
				() -> this.auditLog.entriesFor(ETHIOPIA, "ledger.transaction", original.id().toString()));
		assertThat(audit).singleElement().satisfies(entry -> {
			assertThat(entry.action()).isEqualTo("ledger.transaction.reversed");
			assertThat(entry.actor()).isEqualTo(FINANCE);
			assertThat(entry.details()).contains(reversal.id().toString()).contains("\"300.00\"");
		});
	}

	@Test
	void aReversalNeedsAReasonAndCannotItselfBeReversed() {
		LedgerTransactionView original = inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("20.00"), GATEWAY));

		assertThatIllegalArgumentException()
			.isThrownBy(() -> inEthiopia(() -> this.ledger.reverse(original.id(), FINANCE, " ")));
		LedgerTransactionView reversal = inEthiopia(() -> this.ledger.reverse(original.id(), FINANCE, "Duplicate"));
		assertThatExceptionOfType(LedgerReversalNotAllowedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.ledger.reverse(reversal.id(), FINANCE, "Undo")));
		assertThatExceptionOfType(LedgerTransactionNotFoundException.class)
			.isThrownBy(() -> inEthiopia(() -> this.ledger.reverse(UuidV7.next(), FINANCE, "Nothing")));
	}

	@Test
	void theLedgerIsScopedToTheMarket() {
		LedgerTransactionView posted = inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("10.00"), GATEWAY));

		assertThatExceptionOfType(LedgerTransactionNotFoundException.class)
			.isThrownBy(() -> MarketScope.call(UGANDA, () -> this.ledger.getTransaction(posted.id())));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.ledger.getTransaction(posted.id()));
		assertThatExceptionOfType(MarketScopeRequiredException.class)
			.isThrownBy(() -> this.ledger.recordPaymentReceived(payment(), etb("10.00"), GATEWAY));
		assertThat(MarketScope.call(UGANDA, () -> this.ledger.entries(LedgerAccount.platform(CUSTOMER_RECEIPTS, "ETB"))))
			.extracting(LedgerEntryView::transactionId)
			.doesNotContain(posted.id());
	}

	@Test
	void theTrialBalanceOfEachMarketAndCurrencyAddsUpToZero() {
		inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("1000.00"), GATEWAY));
		inEthiopia(() -> this.ledger.recordGatewayFee(payment(), etb("35.00"), GATEWAY));
		MarketScope.call(UGANDA, () -> this.ledger.recordPaymentReceived(payment(), Money.of("85000", "UGX"), GATEWAY));

		assertThat(sumOfDebitsMinusCredits(inEthiopia(() -> this.ledger.trialBalance("ETB")), "ETB")).isZero();
		assertThat(sumOfDebitsMinusCredits(MarketScope.call(UGANDA, () -> this.ledger.trialBalance("UGX")), "UGX"))
			.isZero();
	}

	private static BigDecimal sumOfDebitsMinusCredits(List<AccountBalanceView> trialBalance, String currency) {
		assertThat(trialBalance).as("%s trial balance", currency).isNotEmpty();
		return trialBalance.stream()
			.map(AccountBalanceView::debitsMinusCredits)
			.reduce(Money.zero(currency), Money::plus)
			.amount()
			.stripTrailingZeros();
	}

	@Test
	void anAccountsBalanceIsTheSumOfItsEntries() {
		inEthiopia(() -> this.ledger.recordRefund(LedgerReference.of("billing.refund", UuidV7.next()), etb("12.34"),
				FINANCE));

		List<LedgerEntryView> entries = inEthiopia(() -> this.ledger.entries(RECEIPTS));
		Money debitsMinusCredits = entries.stream().map(LedgerEntryView::signedAmount).reduce(etb("0"), Money::plus);

		assertThat(inEthiopia(() -> this.ledger.balance(RECEIPTS))).isEqualTo(debitsMinusCredits);
		assertThat(inEthiopia(() -> this.ledger.accountBalance(RECEIPTS)).debitsMinusCredits())
			.isEqualTo(debitsMinusCredits);
	}

	// The database's own checks. These write rows directly, as a bug or a manual change might.

	@Test
	void theDatabaseRejectsATransactionThatDoesNotBalance() {
		UUID receipts = accountId(RECEIPTS);
		UUID revenue = accountId(REVENUE);
		UUID transactionId = UuidV7.next();

		Throwable failure = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
			insertHeader(transactionId, "ETB");
			insertEntry(transactionId, 1, receipts, "DEBIT", "100.00", "ETB");
			insertEntry(transactionId, 2, revenue, "CREDIT", "99.99", "ETB");
			return null;
		}));

		assertThat(failure).isNotNull();
		assertThat(messages(failure)).contains("ledger transaction " + transactionId + " does not balance");
		assertThat(rowCount(transactionId)).isZero();
	}

	@Test
	void theDatabaseRejectsATransactionWithFewerThanTwoEntries() {
		UUID receipts = accountId(RECEIPTS);
		UUID revenue = accountId(REVENUE);
		UUID withoutEntries = UuidV7.next();
		UUID withOneEntry = UuidV7.next();

		Throwable noEntries = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> insertHeader(withoutEntries, "ETB")));
		Throwable oneEntry = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
			insertHeader(withOneEntry, "ETB");
			return insertEntry(withOneEntry, 1, receipts, "DEBIT", "5.00", "ETB");
		}));

		assertThat(messages(noEntries)).contains("ledger transaction " + withoutEntries + " has 0 entries");
		assertThat(messages(oneEntry)).contains("ledger transaction " + withOneEntry + " has 1 entries");
		assertThat(rowCount(withoutEntries) + rowCount(withOneEntry)).isZero();
	}

	@Test
	void theDatabaseRejectsAnEntryInAnotherCurrencyThanItsTransaction() {
		UUID receipts = accountId(RECEIPTS);
		UUID revenue = accountId(REVENUE);
		UUID transactionId = UuidV7.next();

		assertThatExceptionOfType(DataIntegrityViolationException.class)
			.isThrownBy(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
				insertHeader(transactionId, "ETB");
				insertEntry(transactionId, 1, receipts, "DEBIT", "100.00", "ETB");
				return insertEntry(transactionId, 2, revenue, "CREDIT", "100.00", "UGX");
			}))
			.withMessageContaining("violates foreign key constraint");
		assertThat(rowCount(transactionId)).isZero();
	}

	@Test
	void theDatabaseRejectsAnAmountFinerThanItsCurrency() {
		UUID receipts = accountId(RECEIPTS);
		UUID revenue = accountId(REVENUE);
		UUID transactionId = UuidV7.next();

		Throwable failure = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
			insertHeader(transactionId, "ETB");
			insertEntry(transactionId, 1, receipts, "DEBIT", "10.005", "ETB");
			return insertEntry(transactionId, 2, revenue, "CREDIT", "10.005", "ETB");
		}));

		assertThat(messages(failure)).contains("more decimal places than their currency allows");
		assertThat(rowCount(transactionId)).isZero();
	}

	@Test
	void transactionsEntriesAndAccountsCannotBeChangedOrDeleted() {
		LedgerTransactionView posted = inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("60.00"), GATEWAY));
		UUID id = posted.id();

		assertRejected("update ledger_entries set amount = amount + 1 where transaction_id = :id", id,
				"ledger_entries is append-only: UPDATE is not allowed");
		assertRejected("delete from ledger_entries where transaction_id = :id", id,
				"ledger_entries is append-only: DELETE is not allowed");
		assertRejected("update ledger_transactions set reason = 'edited' where id = :id", id,
				"ledger_transactions is append-only: UPDATE is not allowed");
		assertRejected("delete from ledger_transactions where id = :id", id,
				"ledger_transactions is append-only: DELETE is not allowed");
		assertRejected("update ledger_accounts set currency = 'UGX' where id in"
				+ " (select account_id from ledger_entries where transaction_id = :id)", id,
				"ledger_accounts is append-only: UPDATE is not allowed");
		assertRejected("delete from ledger_accounts where id in"
				+ " (select account_id from ledger_entries where transaction_id = :id)", id,
				"ledger_accounts is append-only: DELETE is not allowed");
		assertRejected("update ledger_transactions set created_txid = pg_current_xact_id() where id = :id", id,
				"ledger_transactions is append-only: UPDATE is not allowed");
		assertThat(inEthiopia(() -> this.ledger.getTransaction(id))).isEqualTo(posted);
	}

	/**
	 * TRUNCATE skips row triggers, so each table has a statement trigger. Run inside a transaction
	 * that is always rolled back, so a missing trigger cannot wipe the shared test database. CASCADE
	 * is needed for tables that other ledger tables reference; the named table's trigger fires first.
	 */
	@Test
	void noLedgerTableCanBeTruncated() {
		inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("3.00"), GATEWAY));

		for (String table : List.of("ledger_entries", "ledger_transactions", "ledger_accounts", "ledger_earnings")) {
			Throwable failure = LedgerTestSupport.failureOfRolledBack(this.transactionManager, this.jdbc,
					"truncate " + table + " cascade");
			assertThat(messages(failure)).as("truncate %s", table)
				.contains(table + " is append-only: TRUNCATE is not allowed");
		}
		assertThat(transactionCount(null)).isPositive();
	}

	/**
	 * A committed transaction is closed: balanced lines appended to it later, in another database
	 * transaction, are refused with SQLSTATE 23001 (restrict_violation), and nothing changes.
	 */
	@Test
	void balancedLinesCannotBeAppendedToACommittedTransaction() {
		LedgerTransactionView posted = inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("70.00"), GATEWAY));
		UUID receipts = accountId(RECEIPTS);
		UUID revenue = accountId(REVENUE);

		Throwable failure = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
			insertEntry(posted.id(), 3, revenue, "DEBIT", "1000.00", "ETB");
			return insertEntry(posted.id(), 4, receipts, "CREDIT", "1000.00", "ETB");
		}));

		assertThat(LedgerTestSupport.sqlState(failure)).isEqualTo("23001");
		assertThat(messages(failure)).contains("ledger transaction " + posted.id() + " is closed");
		assertThat(inEthiopia(() -> this.ledger.getTransaction(posted.id()))).isEqualTo(posted);
	}

	@Test
	void theDatabaseRefusesToReverseAReversal() {
		LedgerTransactionView original = inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("8.00"), GATEWAY));
		LedgerTransactionView reversal = inEthiopia(() -> this.ledger.reverse(original.id(), FINANCE, "Duplicate"));
		UUID receipts = accountId(RECEIPTS);
		UUID revenue = accountId(REVENUE);
		UUID transactionId = UuidV7.next();

		Throwable failure = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA, () -> {
			this.jdbc.sql("""
					insert into ledger_transactions (id, market_id, source_key, posting_rule, reference_type, reference_id,
					  currency, reverses_transaction_id, actor_type, actor_id, posted_at)
					values (:id, :marketId, :sourceKey, 'reversal', 'ledger.transaction', :reversed, 'ETB', :reversed,
					  'STAFF', 'staff-test', :postedAt)""")
				.param("id", transactionId)
				.param("marketId", ETHIOPIA)
				.param("sourceKey", "manual-test:" + transactionId)
				.param("reversed", reversal.id())
				.param("postedAt", OffsetDateTime.parse("2026-12-20T10:00:00Z"))
				.update();
			insertEntry(transactionId, 1, receipts, "DEBIT", "8.00", "ETB");
			return insertEntry(transactionId, 2, revenue, "CREDIT", "8.00", "ETB");
		}));

		assertThat(messages(failure)).contains("ledger transaction " + transactionId + " would reverse a reversal");
		assertThat(rowCount(transactionId)).isZero();
	}

	@Test
	void theDatabaseRefusesAReversalInAnotherCurrencyThanTheTransactionItReverses() {
		LedgerTransactionView original = inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("6.00"), GATEWAY));
		UUID transactionId = UuidV7.next();

		Throwable failure = catchThrowable(() -> LedgerTestSupport.inTransaction(this.transactionManager, ETHIOPIA,
				() -> LedgerTestSupport.insertHeader(this.jdbc, transactionId, ETHIOPIA, "UGX", "reversal",
						"manual-test:" + transactionId, null, original.id())));

		assertThat(messages(failure))
			.contains("ledger transaction " + transactionId + " is not in the currency of the transaction it reverses");
		assertThat(rowCount(transactionId)).isZero();
	}

	@Test
	void onlyStaffOrTheSystemMayReverseATransaction() {
		LedgerTransactionView original = inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("9.00"), GATEWAY));

		assertThatExceptionOfType(LedgerReversalNotAllowedException.class)
			.isThrownBy(() -> inEthiopia(() -> this.ledger.reverse(original.id(), GATEWAY, "Gateway says so")))
			.withMessage("Only staff or the system may reverse a ledger transaction, not GATEWAY");
		assertThatExceptionOfType(LedgerReversalNotAllowedException.class).isThrownBy(
				() -> inEthiopia(() -> this.ledger.reverse(original.id(), Actor.provider("provider-1"), "Mine")));
		assertThat(inEthiopia(() -> this.ledger.reverse(original.id(), Actor.system("reconciliation"), "Duplicate"))
			.reversesTransactionId()).isEqualTo(original.id());
	}

	private void assertRejected(String sql, UUID id, String message) {
		assertThatExceptionOfType(DataAccessException.class)
			.isThrownBy(() -> this.jdbc.sql(sql).param("id", id).update())
			.withMessageContaining(message);
	}

	private Object insertHeader(UUID transactionId, String currency) {
		UUID reference = UuidV7.next();
		return this.jdbc.sql("""
				insert into ledger_transactions (id, market_id, source_key, posting_rule, reference_type, reference_id,
				  currency, actor_type, actor_id, posted_at)
				values (:id, :marketId, :sourceKey, 'manual-test', 'test.manual', :referenceId, :currency, 'STAFF',
				  'staff-test', :postedAt)""")
			.param("id", transactionId)
			.param("marketId", ETHIOPIA)
			.param("sourceKey", "manual-test:" + transactionId)
			.param("referenceId", reference)
			.param("currency", currency)
			.param("postedAt", OffsetDateTime.parse("2026-12-20T10:00:00Z"))
			.update();
	}

	private Object insertEntry(UUID transactionId, int lineNo, UUID accountId, String side, String amount,
			String currency) {
		return this.jdbc.sql("""
				insert into ledger_entries (id, market_id, transaction_id, line_no, account_id, side, amount, currency)
				values (:id, :marketId, :transactionId, :lineNo, :accountId, :side, :amount, :currency)""")
			.param("id", UuidV7.next())
			.param("marketId", ETHIOPIA)
			.param("transactionId", transactionId)
			.param("lineNo", lineNo)
			.param("accountId", accountId)
			.param("side", side)
			.param("amount", new BigDecimal(amount))
			.param("currency", currency)
			.update();
	}

	/** The ID of a platform account, posting a small payment first so that it exists. */
	private UUID accountId(LedgerAccount account) {
		inEthiopia(() -> this.ledger.recordPaymentReceived(payment(), etb("1.00"), GATEWAY));
		return this.jdbc.sql("""
				select id from ledger_accounts
				where market_id = :marketId and account_type = :type and currency = :currency and holder_id is null""")
			.param("marketId", ETHIOPIA)
			.param("type", account.type().name())
			.param("currency", account.currency())
			.query((rs, rowNum) -> rs.getObject("id", UUID.class))
			.single();
	}

	private long rowCount(UUID transactionId) {
		return this.jdbc.sql("select count(*) from ledger_transactions where id = :id")
			.param("id", transactionId)
			.query(Long.class)
			.single()
				+ this.jdbc.sql("select count(*) from ledger_entries where transaction_id = :id")
					.param("id", transactionId)
					.query(Long.class)
					.single();
	}

	/** Transactions with this source key in Ethiopia, or all of Ethiopia's for {@code null}. */
	private long transactionCount(@Nullable String sourceKey) {
		if (sourceKey == null) {
			return this.jdbc.sql("select count(*) from ledger_transactions where market_id = :marketId")
				.param("marketId", ETHIOPIA)
				.query(Long.class)
				.single();
		}
		return this.jdbc.sql("select count(*) from ledger_transactions where market_id = :marketId and source_key = :key")
			.param("marketId", ETHIOPIA)
			.param("key", sourceKey)
			.query(Long.class)
			.single();
	}

	private static LedgerReference payment() {
		return LedgerReference.of("billing.payment", UuidV7.next());
	}

	private static <T> T inEthiopia(Supplier<T> work) {
		return MarketScope.call(ETHIOPIA, work);
	}

	private static Money etb(String amount) {
		return Money.of(amount, "ETB");
	}

}
