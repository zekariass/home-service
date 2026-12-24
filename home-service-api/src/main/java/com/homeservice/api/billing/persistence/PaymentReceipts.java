package com.homeservice.api.billing.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The receipts of the payments billing has allocated: one per payment and market
 * ({@code payment_receipts}). Written with SQL, because the insert must not fail on a repeat:
 * {@code INSERT ... ON CONFLICT DO NOTHING} waits for a concurrent transaction that holds the same
 * payment, and the following {@code SELECT}, a new statement, sees its committed receipt. This
 * relies on PostgreSQL's default READ COMMITTED isolation (as the ledger's postings do).
 * <p>
 * Not scoped by Hibernate: every statement names {@code market_id} from {@link MarketScope#require()}.
 */
@Component
public class PaymentReceipts {

	private final JdbcClient jdbc;

	PaymentReceipts(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** A stored receipt: the whole payment. */
	public record Receipt(UUID paymentId, Money amount) {
	}

	/**
	 * Stores the payment's receipt unless the market already has one for it (or a concurrent
	 * transaction is storing one: this waits for it to end).
	 * @param amount the whole payment, aligned to its currency
	 * @return whether this call stored it; false if the payment was already received
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean insertIfAbsent(UUID paymentId, Money amount, Instant receivedAt, Actor recordedBy, String source) {
		Timestamp at = Timestamp.from(receivedAt);
		return this.jdbc.sql("""
				INSERT INTO payment_receipts (id, market_id, payment_id, amount, amount_currency, received_at,
				    recorded_by_type, recorded_by_id, source, version, created_at, updated_at)
				VALUES (:id, :marketId, :paymentId, :amount, :currency, :at, :byType, :byId, :source, 0, :at, :at)
				ON CONFLICT (market_id, payment_id) DO NOTHING
				""")
			.param("id", UuidV7.next())
			.param("marketId", MarketScope.require())
			.param("paymentId", paymentId)
			.param("amount", amount.amount())
			.param("currency", amount.currency())
			.param("at", at)
			.param("byType", recordedBy.type().name())
			.param("byId", recordedBy.id())
			.param("source", source)
			.update() == 1;
	}

	/** The market's receipt of a payment, if it has one. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Receipt> find(UUID paymentId) {
		return this.jdbc.sql("""
				SELECT payment_id, amount, amount_currency FROM payment_receipts
				WHERE market_id = :marketId AND payment_id = :paymentId
				""")
			.param("marketId", MarketScope.require())
			.param("paymentId", paymentId)
			.query((rs, row) -> new Receipt(rs.getObject("payment_id", UUID.class),
					Money.of(rs.getBigDecimal("amount"), rs.getString("amount_currency"))))
			.optional();
	}

}
