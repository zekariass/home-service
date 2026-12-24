package com.homeservice.api.ledger.persistence;

import static com.homeservice.api.ledger.persistence.JdbcSupport.instant;
import static com.homeservice.api.ledger.persistence.JdbcSupport.nullableUuid;
import static com.homeservice.api.ledger.persistence.JdbcSupport.string;
import static com.homeservice.api.ledger.persistence.JdbcSupport.utc;
import static com.homeservice.api.ledger.persistence.JdbcSupport.uuid;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.homeservice.api.ledger.AccountBalanceView;
import com.homeservice.api.ledger.EntrySide;
import com.homeservice.api.ledger.LedgerAccount;
import com.homeservice.api.ledger.LedgerAccountType;
import com.homeservice.api.ledger.LedgerEntryView;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.LedgerTransactionView;
import com.homeservice.api.ledger.Posting;
import com.homeservice.api.ledger.PostingLine;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.UnknownCurrencyException;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * Accounts, transactions and entries. Every statement is restricted to the market passed in,
 * which callers take from {@code MarketScope.require()}.
 */
@Repository
public class LedgerJdbcRepository {

	private static final String TRANSACTION_COLUMNS = """
			id, source_key, posting_rule, reference_type, reference_id, currency, earning_id, reverses_transaction_id,
			actor_type, actor_id, reason, correlation_id, posted_at""";

	private final JdbcClient jdbc;

	LedgerJdbcRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Inserts the transaction's header, unless the market already has one with its source key.
	 * @return whether it was inserted; {@code false} means the source key was already posted (by
	 * this or a committed transaction; a concurrent one is waited for)
	 */
	public boolean insertTransaction(UUID id, UUID marketId, Posting posting, Actor actor, @Nullable String reason,
			@Nullable String correlationId, Instant postedAt) {
		return this.jdbc.sql("""
				insert into ledger_transactions (id, market_id, source_key, posting_rule, reference_type, reference_id,
				  currency, earning_id, reverses_transaction_id, actor_type, actor_id, reason, correlation_id, posted_at)
				values (:id, :marketId, :sourceKey, :rule, :referenceType, :referenceId,
				  :currency, :earningId, :reversesTransactionId, :actorType, :actorId, :reason, :correlationId, :postedAt)
				on conflict (market_id, source_key) do nothing""")
			.param("id", id)
			.param("marketId", marketId)
			.param("sourceKey", posting.sourceKey())
			.param("rule", posting.rule())
			.param("referenceType", posting.reference().type())
			.param("referenceId", posting.reference().id())
			.param("currency", posting.currency())
			.param("earningId", posting.earningId())
			.param("reversesTransactionId", posting.reversesTransactionId())
			.param("actorType", actor.type().name())
			.param("actorId", actor.id())
			.param("reason", reason)
			.param("correlationId", correlationId)
			.param("postedAt", utc(postedAt))
			.update() == 1;
	}

	/** Inserts one entry of a transaction, in an account from {@link #accountId}. */
	public void insertEntry(UUID id, UUID marketId, UUID transactionId, int lineNo, UUID accountId, PostingLine line) {
		this.jdbc.sql("""
				insert into ledger_entries (id, market_id, transaction_id, line_no, account_id, side, amount, currency)
				values (:id, :marketId, :transactionId, :lineNo, :accountId, :side, :amount, :currency)""")
			.param("id", id)
			.param("marketId", marketId)
			.param("transactionId", transactionId)
			.param("lineNo", lineNo)
			.param("accountId", accountId)
			.param("side", line.side().name())
			.param("amount", line.amount().amount())
			.param("currency", line.amount().currency())
			.update();
	}

	/**
	 * The ID of an account, created on first use. Callers that need several accounts resolve
	 * them in a fixed order, so two transactions creating the same new accounts cannot deadlock.
	 */
	public UUID accountId(UUID marketId, LedgerAccount account, Instant now) {
		Optional<UUID> existing = findAccountId(marketId, account);
		if (existing.isPresent()) {
			return existing.get();
		}
		// A concurrent transaction may create the same account; the unique constraint makes this a no-op
		// then (after waiting for it), and the second lookup finds its row.
		this.jdbc.sql("""
				insert into ledger_accounts (id, market_id, account_type, holder_id, currency, created_at)
				values (:id, :marketId, :type, :holderId, :currency, :createdAt)
				on conflict do nothing""")
			.param("id", UuidV7.next())
			.param("marketId", marketId)
			.param("type", account.type().name())
			.param("holderId", account.providerId())
			.param("currency", account.currency())
			.param("createdAt", utc(now))
			.update();
		return findAccountId(marketId, account)
			.orElseThrow(() -> new IllegalStateException("Ledger account " + account + " was not created"));
	}

	private Optional<UUID> findAccountId(UUID marketId, LedgerAccount account) {
		return this.jdbc.sql("select id from ledger_accounts where market_id = :marketId and account_type = :type"
				+ " and currency = :currency and " + holderCondition(account, "ledger_accounts"))
			.param("marketId", marketId)
			.param("type", account.type().name())
			.param("currency", account.currency())
			.params(holderParams(account))
			.query((rs, rowNum) -> uuid(rs, "id"))
			.optional();
	}

	public Optional<LedgerTransactionView> findTransaction(UUID marketId, UUID id) {
		return this.jdbc.sql("select " + TRANSACTION_COLUMNS
				+ " from ledger_transactions where market_id = :marketId and id = :id")
			.param("marketId", marketId)
			.param("id", id)
			.query((rs, rowNum) -> header(rs))
			.optional()
			.map(header -> header.withEntries(entriesOf(marketId, header.id())));
	}

	public Optional<LedgerTransactionView> findTransactionBySourceKey(UUID marketId, String sourceKey) {
		return this.jdbc.sql("select " + TRANSACTION_COLUMNS
				+ " from ledger_transactions where market_id = :marketId and source_key = :sourceKey")
			.param("marketId", marketId)
			.param("sourceKey", sourceKey)
			.query((rs, rowNum) -> header(rs))
			.optional()
			.map(header -> header.withEntries(entriesOf(marketId, header.id())));
	}

	/** The transactions of an earning's lifecycle, in the order they were posted. */
	public List<LedgerTransactionView> transactionsOfEarning(UUID marketId, UUID earningId) {
		return this.jdbc.sql("select " + TRANSACTION_COLUMNS
				+ " from ledger_transactions where market_id = :marketId and earning_id = :earningId order by posted_at, id")
			.param("marketId", marketId)
			.param("earningId", earningId)
			.query((rs, rowNum) -> header(rs))
			.list()
			.stream()
			.map(header -> header.withEntries(entriesOf(marketId, header.id())))
			.toList();
	}

	/** The ID of the transaction that reverses {@code transactionId}, if it has been reversed. */
	public Optional<UUID> findReversalOf(UUID marketId, UUID transactionId) {
		return this.jdbc.sql("""
				select id from ledger_transactions
				where market_id = :marketId and reverses_transaction_id = :transactionId""")
			.param("marketId", marketId)
			.param("transactionId", transactionId)
			.query((rs, rowNum) -> uuid(rs, "id"))
			.optional();
	}

	private List<LedgerEntryView> entriesOf(UUID marketId, UUID transactionId) {
		return this.jdbc.sql("""
				select e.transaction_id, e.line_no, e.side, e.amount, e.currency, c.exponent, a.account_type, a.holder_id
				from ledger_entries e
				join ledger_accounts a on a.id = e.account_id and a.market_id = e.market_id
				join currencies c on c.code = e.currency
				where e.market_id = :marketId and e.transaction_id = :transactionId
				order by e.line_no""")
			.param("marketId", marketId)
			.param("transactionId", transactionId)
			.query((rs, rowNum) -> entry(rs))
			.list();
	}

	/** Every entry of one account, oldest transaction first. */
	public List<LedgerEntryView> entriesOf(UUID marketId, LedgerAccount account) {
		return this.jdbc.sql("""
				select e.transaction_id, e.line_no, e.side, e.amount, e.currency, c.exponent, a.account_type, a.holder_id
				from ledger_entries e
				join ledger_accounts a on a.id = e.account_id and a.market_id = e.market_id
				join currencies c on c.code = e.currency
				join ledger_transactions t on t.id = e.transaction_id and t.market_id = e.market_id
				where e.market_id = :marketId and a.account_type = :type and a.currency = :currency and\s"""
				+ holderCondition(account, "a") + " order by t.posted_at, t.id, e.line_no")
			.param("marketId", marketId)
			.param("type", account.type().name())
			.param("currency", account.currency())
			.params(holderParams(account))
			.query((rs, rowNum) -> entry(rs))
			.list();
	}

	/** The debit and credit totals of one account; zero for an account without entries. */
	public AccountBalanceView balanceOf(UUID marketId, LedgerAccount account) {
		int exponent = exponentOf(account.currency());
		return this.jdbc.sql("""
				select coalesce(sum(e.amount) filter (where e.side = 'DEBIT'), 0) as debits,
				       coalesce(sum(e.amount) filter (where e.side = 'CREDIT'), 0) as credits
				from ledger_entries e
				join ledger_accounts a on a.id = e.account_id and a.market_id = e.market_id
				where e.market_id = :marketId and a.account_type = :type and a.currency = :currency and\s"""
				+ holderCondition(account, "a"))
			.param("marketId", marketId)
			.param("type", account.type().name())
			.param("currency", account.currency())
			.params(holderParams(account))
			.query((rs, rowNum) -> AccountBalanceView.of(account, money(rs, "debits", account.currency(), exponent),
					money(rs, "credits", account.currency(), exponent)))
			.single();
	}

	/** The totals of every account a provider holds in one currency, by account type. */
	public Map<LedgerAccountType, AccountBalanceView> providerBalances(UUID marketId, UUID providerId, String currency) {
		int exponent = exponentOf(currency);
		Map<LedgerAccountType, AccountBalanceView> balances = new EnumMap<>(LedgerAccountType.class);
		this.jdbc.sql("""
				select a.account_type,
				       coalesce(sum(e.amount) filter (where e.side = 'DEBIT'), 0) as debits,
				       coalesce(sum(e.amount) filter (where e.side = 'CREDIT'), 0) as credits
				from ledger_accounts a
				left join ledger_entries e on e.account_id = a.id and e.market_id = a.market_id
				where a.market_id = :marketId and a.holder_id = :providerId and a.currency = :currency
				group by a.account_type""")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.param("currency", currency)
			.query((rs, rowNum) -> {
				LedgerAccountType type = LedgerAccountType.valueOf(string(rs, "account_type"));
				return AccountBalanceView.of(LedgerAccount.provider(type, providerId, currency),
						money(rs, "debits", currency, exponent), money(rs, "credits", currency, exponent));
			})
			.list()
			.forEach(balance -> balances.put(balance.account().type(), balance));
		return balances;
	}

	/** The totals of every account of the market in one currency: its trial balance. */
	public List<AccountBalanceView> trialBalance(UUID marketId, String currency) {
		int exponent = exponentOf(currency);
		return this.jdbc.sql("""
				select a.account_type, a.holder_id,
				       coalesce(sum(e.amount) filter (where e.side = 'DEBIT'), 0) as debits,
				       coalesce(sum(e.amount) filter (where e.side = 'CREDIT'), 0) as credits
				from ledger_accounts a
				left join ledger_entries e on e.account_id = a.id and e.market_id = a.market_id
				where a.market_id = :marketId and a.currency = :currency
				group by a.id, a.account_type, a.holder_id
				order by a.account_type, a.holder_id""")
			.param("marketId", marketId)
			.param("currency", currency)
			.query((rs, rowNum) -> AccountBalanceView.of(
					new LedgerAccount(LedgerAccountType.valueOf(string(rs, "account_type")),
							nullableUuid(rs, "holder_id"), currency),
					money(rs, "debits", currency, exponent), money(rs, "credits", currency, exponent)))
			.list();
	}

	private static String holderCondition(LedgerAccount account, String alias) {
		return (account.providerId() == null) ? alias + ".holder_id is null" : alias + ".holder_id = :holderId";
	}

	private static Map<String, ?> holderParams(LedgerAccount account) {
		return (account.providerId() == null) ? Map.of() : Map.of("holderId", account.providerId());
	}

	private static Money money(ResultSet rs, String column, String currency, int exponent) throws SQLException {
		return JdbcSupport.money(rs, column, currency, exponent);
	}

	/**
	 * The configured exponent of a currency (platform reference data).
	 * @throws com.homeservice.api.shared.money.UnknownCurrencyException if it is not configured
	 */
	private int exponentOf(String currency) {
		return this.jdbc.sql("select exponent from currencies where code = :code")
			.param("code", currency)
			.query((rs, rowNum) -> rs.getInt("exponent"))
			.optional()
			.orElseThrow(() -> new UnknownCurrencyException(currency));
	}

	private static LedgerEntryView entry(ResultSet rs) throws SQLException {
		String currency = string(rs, "currency");
		LedgerAccount account = new LedgerAccount(LedgerAccountType.valueOf(string(rs, "account_type")),
				nullableUuid(rs, "holder_id"), currency);
		return new LedgerEntryView(uuid(rs, "transaction_id"), rs.getInt("line_no"),
				account, EntrySide.valueOf(string(rs, "side")), JdbcSupport.money(rs, "amount", currency, rs.getInt("exponent")));
	}

	private static Header header(ResultSet rs) throws SQLException {
		return new Header(uuid(rs, "id"), string(rs, "source_key"), string(rs, "posting_rule"),
				LedgerReference.of(string(rs, "reference_type"), uuid(rs, "reference_id")), string(rs, "currency"),
				nullableUuid(rs, "earning_id"), nullableUuid(rs, "reverses_transaction_id"),
				new Actor(ActorType.valueOf(string(rs, "actor_type")), string(rs, "actor_id")), rs.getString("reason"),
				rs.getString("correlation_id"), instant(rs, "posted_at"));
	}

	/** A transaction row before its entries are read. */
	private record Header(UUID id, String sourceKey, String postingRule, LedgerReference reference, String currency,
			@Nullable UUID earningId, @Nullable UUID reversesTransactionId, Actor actor, @Nullable String reason,
			@Nullable String correlationId, Instant postedAt) {

		LedgerTransactionView withEntries(List<LedgerEntryView> entries) {
			return new LedgerTransactionView(this.id, this.sourceKey, this.postingRule, this.reference, this.currency,
					this.earningId, this.reversesTransactionId, this.actor, this.reason, this.correlationId,
					this.postedAt, entries);
		}

	}

}
