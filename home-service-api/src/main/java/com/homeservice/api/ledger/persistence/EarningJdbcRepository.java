package com.homeservice.api.ledger.persistence;

import static com.homeservice.api.ledger.persistence.JdbcSupport.instant;
import static com.homeservice.api.ledger.persistence.JdbcSupport.string;
import static com.homeservice.api.ledger.persistence.JdbcSupport.utc;
import static com.homeservice.api.ledger.persistence.JdbcSupport.uuid;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.homeservice.api.ledger.EarningStatus;
import com.homeservice.api.ledger.EarningView;
import com.homeservice.api.ledger.LedgerReference;
import com.homeservice.api.ledger.NewEarning;
import com.homeservice.api.shared.money.Money;

/**
 * Provider earnings. Every statement is restricted to the market passed in, which callers take
 * from {@code MarketScope.require()}.
 */
@Repository
public class EarningJdbcRepository {

	/** The earning's columns and its currency's exponent, from {@link #FROM}. */
	private static final String SELECT = """
			select le.id, le.source_key, le.provider_id, le.reference_type, le.reference_id, le.pay_rule_version,
			  le.status, le.currency, c.exponent, le.gross_amount, le.withheld_amount, le.net_amount,
			  le.work_completed_at, le.available_at, le.version, le.created_at, le.updated_at""";

	private static final String FROM = " from ledger_earnings le join currencies c on c.code = le.currency";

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
				  available_at, version, created_at, updated_at)
				values (:id, :marketId, :sourceKey, :providerId, :referenceType, :referenceId,
				  :payRuleVersion, :status, :currency, :gross, :withheld, :net, :workCompletedAt,
				  :availableAt, 0, :now, :now)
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
	 */
	public Optional<EarningView> lock(UUID marketId, UUID id) {
		return this.jdbc.sql(SELECT + FROM + " where le.market_id = :marketId and le.id = :id for update of le")
			.param("marketId", marketId)
			.param("id", id)
			.query((rs, rowNum) -> earning(rs))
			.optional();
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
	 * Moves the earning to {@code status} if it still has {@code expectedVersion}, raising its
	 * version.
	 * @return whether it was updated; {@code false} means another transaction changed it first
	 */
	public boolean updateStatus(UUID marketId, UUID id, long expectedVersion, EarningStatus status, Instant now) {
		return this.jdbc.sql("""
				update ledger_earnings set status = :status, version = version + 1, updated_at = :now
				where market_id = :marketId and id = :id and version = :expectedVersion""")
			.param("status", status.name())
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedVersion", expectedVersion)
			.update() == 1;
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
				instant(rs, "updated_at"));
	}

}
