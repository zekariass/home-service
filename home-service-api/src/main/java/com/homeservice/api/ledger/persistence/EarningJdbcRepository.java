package com.homeservice.api.ledger.persistence;

import static com.homeservice.api.ledger.persistence.JdbcSupport.instant;
import static com.homeservice.api.ledger.persistence.JdbcSupport.nullableUuid;
import static com.homeservice.api.ledger.persistence.JdbcSupport.string;
import static com.homeservice.api.ledger.persistence.JdbcSupport.utc;
import static com.homeservice.api.ledger.persistence.JdbcSupport.uuid;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.homeservice.api.ledger.EarningPayLine;
import com.homeservice.api.ledger.EarningStatus;
import com.homeservice.api.ledger.EarningView;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.NewEarning;
import com.homeservice.api.ledger.payrules.PayRuleType;
import com.homeservice.api.shared.money.Money;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Provider earnings. Every statement is restricted to the market passed in, which callers take
 * from {@code MarketScope.require()}.
 */
@Repository
public class EarningJdbcRepository {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** The earning's columns, its currency's exponent and whether it is held, from {@link #FROM}. */
	private static final String SELECT = """
			select le.id, le.source_key, le.provider_id, le.reference_type, le.reference_id, le.pay_rule_version,
			  le.status, le.currency, c.exponent, le.gross_amount, le.withheld_amount, le.net_amount,
			  le.work_completed_at, le.available_at, le.version, le.created_at, le.updated_at,
			  le.occurrence_id, le.assignment_id, le.pay_lines::text as pay_lines,
			  coalesce(le.status_changed_at, le.updated_at) as status_changed_at,
			  exists (select 1 from ledger_earning_holds h
			          where h.earning_id = le.id and h.market_id = le.market_id and h.released_at is null) as on_hold,
			  exists (select 1 from ledger_earning_reversals r
			          where r.earning_id = le.id and r.market_id = le.market_id
			            and r.status = 'PENDING_APPROVAL') as reversal_waiting""";

	private static final String FROM = " from ledger_earnings le join currencies c on c.code = le.currency";

	/** The start of a locking statement: the earnings' IDs only ({@link #lock}). */
	private static final String LOCK = "select le.id from ledger_earnings le where le.market_id = :marketId";

	private final JdbcClient jdbc;

	EarningJdbcRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Inserts a new earning, unless the market already has one with its source key.
	 * @return whether it was inserted
	 */
	public boolean insert(UUID id, UUID marketId, NewEarning earning, EarningStatus status, Money withheld, Money net,
			Instant availableAt, Instant now) {
		return this.jdbc.sql("""
				insert into ledger_earnings (id, market_id, source_key, provider_id, reference_type, reference_id,
				  pay_rule_version, status, currency, gross_amount, withheld_amount, net_amount, work_completed_at,
				  available_at, version, created_at, updated_at, occurrence_id, assignment_id, pay_lines,
				  status_changed_at)
				values (:id, :marketId, :sourceKey, :providerId, :referenceType, :referenceId,
				  :payRuleVersion, :status, :currency, :gross, :withheld, :net, :workCompletedAt,
				  :availableAt, 0, :now, :now, :occurrenceId, :assignmentId, cast(:payLines as jsonb), :now)
				on conflict (market_id, source_key) do nothing""")
			.param("id", id)
			.param("marketId", marketId)
			.param("sourceKey", earning.sourceKey())
			.param("providerId", earning.providerId())
			.param("referenceType", earning.reference().type())
			.param("referenceId", earning.reference().id())
			.param("payRuleVersion", earning.payRuleVersion())
			.param("status", status.name())
			.param("currency", earning.gross().currency())
			.param("gross", earning.gross().amount())
			.param("withheld", withheld.amount())
			.param("net", net.amount())
			.param("workCompletedAt", utc(earning.workCompletedAt()))
			.param("availableAt", utc(availableAt))
			.param("now", utc(now))
			.param("occurrenceId", earning.occurrenceId())
			.param("assignmentId", earning.assignmentId())
			.param("payLines", earning.payLines().isEmpty() ? null : payLinesJson(earning.payLines()))
			.update() == 1;
	}

	public Optional<EarningView> find(UUID marketId, UUID id) {
		return this.jdbc.sql(SELECT + FROM + " where le.market_id = :marketId and le.id = :id")
			.param("marketId", marketId)
			.param("id", id)
			.query((rs, rowNum) -> earning(rs))
			.optional();
	}

	/**
	 * The earning, locked until the transaction ends, so concurrent transitions of one earning run
	 * one after the other and the second sees the first's status. Only the earning's row is locked,
	 * not its currency's.
	 * <p>
	 * <b>Lock first, then read.</b> The lock statement returns only the ID, and the earning is read
	 * in a new statement after the lock is granted. In READ COMMITTED, a statement that waited for
	 * the lock re-reads only the locked row; subqueries in it (whether the earning is held, whether a
	 * reversal waits) would still see the snapshot taken before the lock holder committed, and miss a
	 * hold placed meanwhile. Every writer of holds and reversal requests takes this lock first
	 * ({@code EarningsService}, {@code EarningAdminService}), so the read after it is exact.
	 */
	public Optional<EarningView> lock(UUID marketId, UUID id) {
		boolean locked = !this.jdbc.sql(LOCK + " and le.id = :id for update")
			.param("marketId", marketId)
			.param("id", id)
			.query(UUID.class)
			.list()
			.isEmpty();
		return locked ? find(marketId, id) : Optional.empty();
	}

	/**
	 * As {@link #lock}, but never waits: empty when another transaction holds the row (or there is
	 * none). For the release timer, which retries later rather than wait.
	 */
	public Optional<EarningView> tryLock(UUID marketId, UUID id) {
		boolean locked = !this.jdbc.sql(LOCK + " and le.id = :id for update skip locked")
			.param("marketId", marketId)
			.param("id", id)
			.query(UUID.class)
			.list()
			.isEmpty();
		return locked ? find(marketId, id) : Optional.empty();
	}

	/** The earnings of a visit, locked in ascending ID order (the ledger's lock order), then read ({@link #lock}). */
	public List<EarningView> lockByOccurrence(UUID marketId, UUID occurrenceId) {
		List<UUID> locked = this.jdbc.sql(LOCK + " and le.occurrence_id = :occurrenceId order by le.id for update")
			.param("marketId", marketId)
			.param("occurrenceId", occurrenceId)
			.query(UUID.class)
			.list();
		return findAll(marketId, locked);
	}

	/** These earnings, locked in ascending ID order (the ledger's lock order), then read ({@link #lock}). */
	public List<EarningView> lockAll(UUID marketId, Collection<UUID> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		List<UUID> locked = this.jdbc.sql(LOCK + " and le.id in (:ids) order by le.id for update")
			.param("marketId", marketId)
			.param("ids", List.copyOf(ids))
			.query(UUID.class)
			.list();
		return findAll(marketId, locked);
	}

	/** These earnings, in ascending ID order, read in a statement of their own. */
	private List<EarningView> findAll(UUID marketId, List<UUID> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		return this.jdbc.sql(SELECT + FROM + " where le.market_id = :marketId and le.id in (:ids) order by le.id")
			.param("marketId", marketId)
			.param("ids", ids)
			.query((rs, rowNum) -> earning(rs))
			.list();
	}

	public Optional<EarningView> findBySourceKey(UUID marketId, String sourceKey) {
		return this.jdbc.sql(SELECT + FROM + " where le.market_id = :marketId and le.source_key = :sourceKey")
			.param("marketId", marketId)
			.param("sourceKey", sourceKey)
			.query((rs, rowNum) -> earning(rs))
			.optional();
	}

	/** A provider's earnings, oldest first. */
	public List<EarningView> findByProvider(UUID marketId, UUID providerId) {
		return this.jdbc
			.sql(SELECT + FROM + " where le.market_id = :marketId and le.provider_id = :providerId order by le.created_at, le.id")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.query((rs, rowNum) -> earning(rs))
			.list();
	}

	/**
	 * One page of earnings, newest work first ({@code work_completed_at}, then ID, both descending),
	 * after the cursor's earning if given, matching every filter given.
	 * @param onHold only earnings with (true) or without (false) an open hold
	 * @param limit at most this many
	 */
	public List<EarningView> page(UUID marketId, @Nullable UUID providerId, @Nullable UUID occurrenceId,
			Set<EarningStatus> statuses, @Nullable Boolean onHold, @Nullable Instant afterWorkCompletedAt,
			@Nullable UUID afterId, int limit) {
		StringBuilder sql = new StringBuilder(SELECT).append(FROM).append(" where le.market_id = :marketId");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", marketId);
		if (providerId != null) {
			sql.append(" and le.provider_id = :providerId");
			params.put("providerId", providerId);
		}
		if (occurrenceId != null) {
			sql.append(" and le.occurrence_id = :occurrenceId");
			params.put("occurrenceId", occurrenceId);
		}
		if (!statuses.isEmpty()) {
			sql.append(" and le.status in (:statuses)");
			params.put("statuses", statuses.stream().map(Enum::name).toList());
		}
		if (onHold != null) {
			sql.append(onHold ? " and" : " and not").append(
					" exists (select 1 from ledger_earning_holds h where h.earning_id = le.id and h.market_id = le.market_id and h.released_at is null)");
		}
		if (afterWorkCompletedAt != null && afterId != null) {
			sql.append(" and (le.work_completed_at, le.id) < (:afterAt, :afterId)");
			params.put("afterAt", utc(afterWorkCompletedAt));
			params.put("afterId", afterId);
		}
		sql.append(" order by le.work_completed_at desc, le.id desc limit :limit");
		params.put("limit", limit);
		return this.jdbc.sql(sql.toString()).params(params).query((rs, rowNum) -> earning(rs)).list();
	}

	/**
	 * Moves the earning to {@code status} if it still has {@code expectedVersion}, raising its
	 * version.
	 * @return whether it was updated; {@code false} means another transaction changed it first
	 */
	public boolean updateStatus(UUID marketId, UUID id, long expectedVersion, EarningStatus status, Instant now) {
		return this.jdbc.sql("""
				update ledger_earnings set status = :status, version = version + 1, updated_at = :now,
				  status_changed_at = :now
				where market_id = :marketId and id = :id and version = :expectedVersion""")
			.param("status", status.name())
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedVersion", expectedVersion)
			.update() == 1;
	}

	/**
	 * Raises the earning's version without changing its status: a hold placed or released, or a
	 * reversal requested or decided (ledger.yaml: lockVersion rises with every change).
	 * @return whether it was updated; {@code false} means another transaction changed it first
	 */
	public boolean touch(UUID marketId, UUID id, long expectedVersion, Instant now) {
		return this.jdbc.sql("""
				update ledger_earnings set version = version + 1, updated_at = :now,
				  status_changed_at = coalesce(status_changed_at, updated_at)
				where market_id = :marketId and id = :id and version = :expectedVersion""")
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedVersion", expectedVersion)
			.update() == 1;
	}

	/** The currencies of the provider's payable and tip accounts in the market, in code order. */
	public List<String> currenciesOf(UUID marketId, UUID providerId) {
		return this.jdbc.sql("""
				select distinct currency from ledger_accounts
				where market_id = :marketId and holder_id = :providerId order by currency""")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.query((rs, rowNum) -> string(rs, "currency"))
			.list();
	}

	/** The net of the provider's PAID earnings in one currency, at the currency's exponent. */
	public Money paidNet(UUID marketId, UUID providerId, String currency, int exponent) {
		BigDecimal paid = this.jdbc.sql("""
				select coalesce(sum(net_amount), 0) from ledger_earnings
				where market_id = :marketId and provider_id = :providerId and currency = :currency and status = 'PAID'""")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.param("currency", currency)
			.query(BigDecimal.class)
			.single();
		return Money.of(paid.setScale(exponent, RoundingMode.UNNECESSARY), currency);
	}

	/**
	 * The accruals and reversals of the provider's earnings in one currency posted in
	 * {@code [from, to)} (both optional), in the order posted: what a pay statement lists.
	 */
	public List<EarningPosting> postings(UUID marketId, UUID providerId, String currency, @Nullable Instant from,
			@Nullable Instant to) {
		StringBuilder sql = new StringBuilder("select t.posting_rule, t.posted_at, t.id as transaction_id, ")
			.append(SELECT.substring("select ".length()))
			.append(FROM)
			.append(" join ledger_transactions t on t.earning_id = le.id and t.market_id = le.market_id")
			.append(" where le.market_id = :marketId and le.provider_id = :providerId and le.currency = :currency")
			.append(" and t.posting_rule in ('earning-accrued', 'earning-reversed')");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", marketId);
		params.put("providerId", providerId);
		params.put("currency", currency);
		if (from != null) {
			sql.append(" and t.posted_at >= :from");
			params.put("from", utc(from));
		}
		if (to != null) {
			sql.append(" and t.posted_at < :to");
			params.put("to", utc(to));
		}
		sql.append(" order by t.posted_at, t.id");
		return this.jdbc.sql(sql.toString())
			.params(params)
			.query((rs, rowNum) -> new EarningPosting(string(rs, "posting_rule").equals("earning-reversed"),
					instant(rs, "posted_at"), uuid(rs, "transaction_id"), earning(rs)))
			.list();
	}

	/**
	 * The calendar months in {@code zone} (their first days, newest first) in which the ledger
	 * posted at least one line of the provider's pay statement in one currency: an accrual or
	 * reversal of their earnings ({@link #postings}), a tip ({@link #tips}) or a payout item confirmed
	 * PAID (recorded at its {@code paid_at}), before {@code before} if given; at most {@code limit}.
	 * @param zone an IANA time zone (markets store one)
	 */
	public List<LocalDate> monthsWithLines(UUID marketId, UUID providerId, String currency, ZoneId zone,
			@Nullable Instant before, int limit) {
		String beforeCondition = (before != null) ? " and t.posted_at < :before" : "";
		String paidBeforeCondition = (before != null) ? " and i.paid_at < :before" : "";
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", marketId);
		params.put("providerId", providerId);
		params.put("currency", currency);
		params.put("zone", zone.getId());
		params.put("limit", limit);
		if (before != null) {
			params.put("before", utc(before));
		}
		return this.jdbc.sql("""
				select period_start from (
				  select cast(date_trunc('month', t.posted_at at time zone :zone) as date) as period_start
				  from ledger_transactions t
				  join ledger_earnings le on le.id = t.earning_id and le.market_id = t.market_id
				  where t.market_id = :marketId and le.provider_id = :providerId and le.currency = :currency
				    and t.posting_rule in ('earning-accrued', 'earning-reversed')%1$s
				  union
				  select cast(date_trunc('month', t.posted_at at time zone :zone) as date)
				  from ledger_transactions t
				  join ledger_entries e on e.transaction_id = t.id and e.market_id = t.market_id
				  join ledger_accounts a on a.id = e.account_id and a.market_id = e.market_id
				  where t.market_id = :marketId and t.posting_rule = 'tip-received' and e.side = 'CREDIT'
				    and a.account_type = 'TIPS_PAYABLE' and a.holder_id = :providerId and a.currency = :currency%1$s
				  union
				  select cast(date_trunc('month', i.paid_at at time zone :zone) as date)
				  from ledger_payout_items i
				  where i.market_id = :marketId and i.provider_id = :providerId and i.currency = :currency
				    and i.status = 'PAID'%2$s
				) periods
				order by period_start desc limit :limit""".formatted(beforeCondition, paidBeforeCondition))
			.params(params)
			.query(LocalDate.class)
			.list();
	}

	/**
	 * The tips credited to the provider's tip account in one currency in {@code [from, to)} (both
	 * optional), in the order posted.
	 */
	public List<TipPosting> tips(UUID marketId, UUID providerId, String currency, int exponent, @Nullable Instant from,
			@Nullable Instant to) {
		StringBuilder sql = new StringBuilder("""
				select t.id, t.posted_at, t.reference_id, e.amount
				from ledger_transactions t
				join ledger_entries e on e.transaction_id = t.id and e.market_id = t.market_id
				join ledger_accounts a on a.id = e.account_id and a.market_id = e.market_id
				where t.market_id = :marketId and t.posting_rule = 'tip-received' and e.side = 'CREDIT'
				  and a.account_type = 'TIPS_PAYABLE' and a.holder_id = :providerId and a.currency = :currency""");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", marketId);
		params.put("providerId", providerId);
		params.put("currency", currency);
		if (from != null) {
			sql.append(" and t.posted_at >= :from");
			params.put("from", utc(from));
		}
		if (to != null) {
			sql.append(" and t.posted_at < :to");
			params.put("to", utc(to));
		}
		sql.append(" order by t.posted_at, t.id");
		return this.jdbc.sql(sql.toString())
			.params(params)
			.query((rs, rowNum) -> new TipPosting(uuid(rs, "id"), instant(rs, "posted_at"), uuid(rs, "reference_id"),
					JdbcSupport.money(rs, "amount", currency, exponent)))
			.list();
	}

	/**
	 * An earning's accrual or reversal as posted.
	 * @param reversal whether it is the reversal ({@code earning-reversed}), else the accrual
	 */
	public record EarningPosting(boolean reversal, Instant postedAt, UUID transactionId, EarningView earning) {

	}

	/** A tip credited to the provider, with the record it was posted for (the tip share). */
	public record TipPosting(UUID transactionId, Instant postedAt, UUID referenceId, Money amount) {

	}

	private static EarningView earning(ResultSet rs) throws SQLException {
		String currency = string(rs, "currency");
		int exponent = rs.getInt("exponent");
		return new EarningView(uuid(rs, "id"), string(rs, "source_key"), uuid(rs, "provider_id"),
				LedgerReference.of(string(rs, "reference_type"), uuid(rs, "reference_id")),
				rs.getString("pay_rule_version"), EarningStatus.valueOf(string(rs, "status")),
				JdbcSupport.money(rs, "gross_amount", currency, exponent),
				JdbcSupport.money(rs, "withheld_amount", currency, exponent),
				JdbcSupport.money(rs, "net_amount", currency, exponent), instant(rs, "work_completed_at"),
				instant(rs, "available_at"), rs.getLong("version"), instant(rs, "created_at"),
				instant(rs, "updated_at"), nullableUuid(rs, "occurrence_id"), nullableUuid(rs, "assignment_id"),
				payLines(rs.getString("pay_lines"), currency, exponent), instant(rs, "status_changed_at"),
				rs.getBoolean("on_hold"), rs.getBoolean("reversal_waiting"));
	}

	private static String payLinesJson(List<EarningPayLine> lines) {
		List<Map<String, Object>> stored = new ArrayList<>();
		for (EarningPayLine line : lines) {
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("ruleId", line.ruleId());
			entry.put("type", line.type().name());
			entry.put("amount", line.amount().amount().toPlainString());
			if (line.paidMinutes() != null) {
				entry.put("paidMinutes", line.paidMinutes());
			}
			stored.add(entry);
		}
		return JSON.writeValueAsString(stored);
	}

	private static List<EarningPayLine> payLines(@Nullable String json, String currency, int exponent) {
		if (json == null) {
			return List.of();
		}
		List<StoredPayLine> stored = JSON.readValue(json, new TypeReference<List<StoredPayLine>>() {
		});
		return stored.stream()
			.map(line -> new EarningPayLine(line.ruleId(), PayRuleType.valueOf(line.type()),
					Money.of(new BigDecimal(line.amount()).setScale(exponent, RoundingMode.UNNECESSARY), currency),
					line.paidMinutes()))
			.toList();
	}

	/** A pay line as stored in {@code pay_lines}. */
	record StoredPayLine(String ruleId, String type, String amount, @Nullable Integer paidMinutes) {

	}

}
