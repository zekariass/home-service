package com.homeservice.api.promotions.persistence;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The promotions module's plain-SQL rows (promotions.yaml USAGE LIMITS and LOCK ORDER): the
 * customers' credit accounts (the lock of step 3), the usage counters of a code and of a code per
 * customer (step 4), changed only by single conditional UPDATEs that the database's CHECKs keep
 * within the limits, the per-line split of each discount, and the code-attempt counters. Every
 * statement names the market itself ({@code market_id = :marketId}, the current
 * {@link MarketScope}): JDBC is not scoped by Hibernate.
 */
@Component
public class PromotionCounters {

	private final JdbcClient jdbc;

	PromotionCounters(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	// --- LOCK ORDER step 3: the customer's credit account ---

	/**
	 * Locks the customer's credit account in the currency, creating it on first use (LOCK ORDER
	 * step 3). Every path that creates or changes one of the customer's discounts takes it first, so
	 * two checkouts of one customer are serialised. Every change to one of the customer's service
	 * credit grants takes it too.
	 * @return the account's ID
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public UUID lockCreditAccount(UUID customerId, String currency, Instant now) {
		createCreditAccount(customerId, currency, now);
		return this.jdbc.sql("""
				select id from service_credit_accounts
				where market_id = :marketId and customer_id = :customerId and currency = :currency
				for update
				""")
			.param("marketId", MarketScope.require())
			.param("customerId", customerId)
			.param("currency", currency)
			.query(UUID.class)
			.single();
	}

	/**
	 * Tries to lock the customer's credit account without waiting, for a timer handler.
	 * @return false when another transaction holds it
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean tryLockCreditAccount(UUID customerId, String currency, Instant now) {
		createCreditAccount(customerId, currency, now);
		return this.jdbc.sql("""
				select id from service_credit_accounts
				where market_id = :marketId and customer_id = :customerId and currency = :currency
				for update skip locked
				""")
			.param("marketId", MarketScope.require())
			.param("customerId", customerId)
			.param("currency", currency)
			.query(UUID.class)
			.optional()
			.isPresent();
	}

	private void createCreditAccount(UUID customerId, String currency, Instant now) {
		this.jdbc.sql("""
				insert into service_credit_accounts (id, market_id, customer_id, currency, created_at)
				values (:id, :marketId, :customerId, :currency, :now)
				on conflict (market_id, customer_id, currency) do nothing
				""")
			.param("id", UuidV7.next())
			.param("marketId", MarketScope.require())
			.param("customerId", customerId)
			.param("currency", currency)
			.param("now", Timestamp.from(now))
			.update();
	}

	/**
	 * Tries to lock the promotion's row without waiting, for a timer handler.
	 * @return false when another transaction holds it, or there is no such promotion
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean tryLockPromotion(UUID promotionId) {
		return this.jdbc.sql("""
				select id from promotions where market_id = :marketId and id = :id for update skip locked
				""")
			.param("marketId", MarketScope.require())
			.param("id", promotionId)
			.query(UUID.class)
			.optional()
			.isPresent();
	}

	// --- LOCK ORDER step 4: the usage counters ---

	/**
	 * Locks the code's counter, then the customer's counter of it if there is one (LOCK ORDER step
	 * 4), before the discounts that hold their uses are locked (step 5).
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lockUses(UUID promotionId, UUID customerId) {
		UUID marketId = MarketScope.require();
		this.jdbc.sql("select id from promotions where market_id = :marketId and id = :id for update")
			.param("marketId", marketId)
			.param("id", promotionId)
			.query(UUID.class)
			.list();
		this.jdbc.sql("""
				select id from promotion_customer_uses
				where market_id = :marketId and promotion_id = :promotionId and customer_id = :customerId
				for update
				""")
			.param("marketId", marketId)
			.param("promotionId", promotionId)
			.param("customerId", customerId)
			.query(UUID.class)
			.list();
	}

	/**
	 * Holds one use of the code: one conditional UPDATE of its counter, which succeeds only while the
	 * promotion is ACTIVE, within its validity and below its usage limit (USAGE LIMITS).
	 * @return false when no use was held (the limit is reached, or the code is not usable now)
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean holdUse(UUID promotionId, Instant now) {
		return this.jdbc.sql("""
				update promotions set uses_counted = uses_counted + 1
				where market_id = :marketId and id = :id and status = 'ACTIVE' and kind = 'CODE'
				  and usage_limit is not null and uses_counted < usage_limit
				  and (valid_from is null or valid_from <= :now) and (valid_until is null or valid_until > :now)
				""")
			.param("marketId", MarketScope.require())
			.param("id", promotionId)
			.param("now", Timestamp.from(now))
			.update() == 1;
	}

	/** Whether the code's uses have reached its usage limit (read after {@link #holdUse} failed). */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean usageLimitReached(UUID promotionId) {
		return this.jdbc.sql("""
				select usage_limit is not null and uses_counted >= usage_limit from promotions
				where market_id = :marketId and id = :id
				""")
			.param("marketId", MarketScope.require())
			.param("id", promotionId)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

	/**
	 * Holds one use of the code by the customer: creates the customer's counter on their first use
	 * (with the code's per-customer limit), then one conditional UPDATE of it. Call after
	 * {@link #holdUse}, in the same transaction (the promotion's counter, then the customer's).
	 * @return false when the customer's limit is reached
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean holdCustomerUse(UUID promotionId, UUID customerId, int usageLimitPerCustomer, Instant now) {
		UUID marketId = MarketScope.require();
		this.jdbc.sql("""
				insert into promotion_customer_uses (id, market_id, promotion_id, customer_id, usage_limit_per_customer,
				    uses_counted, created_at)
				values (:id, :marketId, :promotionId, :customerId, :limit, 0, :now)
				on conflict (promotion_id, customer_id) do nothing
				""")
			.param("id", UuidV7.next())
			.param("marketId", marketId)
			.param("promotionId", promotionId)
			.param("customerId", customerId)
			.param("limit", usageLimitPerCustomer)
			.param("now", Timestamp.from(now))
			.update();
		return this.jdbc.sql("""
				update promotion_customer_uses set uses_counted = uses_counted + 1
				where market_id = :marketId and promotion_id = :promotionId and customer_id = :customerId
				  and uses_counted < usage_limit_per_customer
				""")
			.param("marketId", marketId)
			.param("promotionId", promotionId)
			.param("customerId", customerId)
			.update() == 1;
	}

	/**
	 * Gives back one use of the code, the promotion's then the customer's (a hold released).
	 * @throws IllegalStateException if a counter had no use to give back
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void giveBackUse(UUID promotionId, UUID customerId) {
		UUID marketId = MarketScope.require();
		int promotion = this.jdbc.sql("""
				update promotions set uses_counted = uses_counted - 1
				where market_id = :marketId and id = :id and uses_counted > 0
				""")
			.param("marketId", marketId)
			.param("id", promotionId)
			.update();
		int customer = this.jdbc.sql("""
				update promotion_customer_uses set uses_counted = uses_counted - 1
				where market_id = :marketId and promotion_id = :promotionId and customer_id = :customerId
				  and uses_counted > 0
				""")
			.param("marketId", marketId)
			.param("promotionId", promotionId)
			.param("customerId", customerId)
			.update();
		if (promotion != 1 || customer != 1) {
			throw new IllegalStateException("Promotion " + promotionId + " had no held use to give back");
		}
	}

	// --- The split of a discount across the invoice's lines (Q11) ---

	/** One line's share of a discount. */
	public record LineShare(int lineNumber, BigDecimal amount) {

	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void insertLines(UUID discountId, String currency, List<LineShare> shares, Instant now) {
		UUID marketId = MarketScope.require();
		for (LineShare share : shares) {
			this.jdbc.sql("""
					insert into invoice_discount_lines (id, market_id, discount_id, line_number, amount, amount_currency,
					    created_at)
					values (:id, :marketId, :discountId, :lineNumber, :amount, :currency, :now)
					""")
				.param("id", UuidV7.next())
				.param("marketId", marketId)
				.param("discountId", discountId)
				.param("lineNumber", share.lineNumber())
				.param("amount", share.amount())
				.param("currency", currency)
				.param("now", Timestamp.from(now))
				.update();
		}
	}

	/** The line shares of these discounts, by discount. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Map<UUID, List<LineShare>> linesOf(Collection<UUID> discountIds) {
		Map<UUID, List<LineShare>> lines = new HashMap<>();
		if (discountIds.isEmpty()) {
			return lines;
		}
		this.jdbc.sql("""
				select discount_id, line_number, amount from invoice_discount_lines
				where market_id = :marketId and discount_id in (:ids)
				order by discount_id, line_number
				""")
			.param("marketId", MarketScope.require())
			.param("ids", discountIds)
			.query((rs, row) -> {
				lines.computeIfAbsent(rs.getObject("discount_id", UUID.class), id -> new ArrayList<>())
					.add(new LineShare(rs.getInt("line_number"), rs.getBigDecimal("amount")));
				return row;
			})
			.list();
		return lines;
	}

	// --- The grants a service credit discount reserves ---

	/** How much of one grant a credit discount reserves (while HELD) or spent (once APPLIED). */
	public record GrantShare(UUID grantId, BigDecimal amount) {

	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void insertGrantShares(UUID discountId, String currency, List<GrantShare> shares, Instant now) {
		UUID marketId = MarketScope.require();
		for (GrantShare share : shares) {
			this.jdbc.sql("""
					insert into invoice_discount_grants (id, market_id, discount_id, grant_id, amount, amount_currency,
					    created_at)
					values (:id, :marketId, :discountId, :grantId, :amount, :currency, :now)
					""")
				.param("id", UuidV7.next())
				.param("marketId", marketId)
				.param("discountId", discountId)
				.param("grantId", share.grantId())
				.param("amount", share.amount())
				.param("currency", currency)
				.param("now", Timestamp.from(now))
				.update();
		}
	}

	/** The grant shares of these discounts, by discount, each in ascending grant ID. */
	@Transactional(propagation = Propagation.MANDATORY)
	public Map<UUID, List<GrantShare>> grantsOf(Collection<UUID> discountIds) {
		Map<UUID, List<GrantShare>> grants = new HashMap<>();
		if (discountIds.isEmpty()) {
			return grants;
		}
		this.jdbc.sql("""
				select discount_id, grant_id, amount from invoice_discount_grants
				where market_id = :marketId and discount_id in (:ids)
				order by discount_id, grant_id
				""")
			.param("marketId", MarketScope.require())
			.param("ids", discountIds)
			.query((rs, row) -> {
				grants.computeIfAbsent(rs.getObject("discount_id", UUID.class), id -> new ArrayList<>())
					.add(new GrantShare(rs.getObject("grant_id", UUID.class), rs.getBigDecimal("amount")));
				return row;
			})
			.list();
		return grants;
	}

	/** The IDs of the HELD discounts that reserve part of the grant, in ascending ID (no lock). */
	@Transactional(propagation = Propagation.MANDATORY)
	public List<UUID> heldDiscountsReserving(UUID grantId) {
		return this.jdbc.sql("""
				select d.id from invoice_discount_grants g
				join invoice_discounts d on d.id = g.discount_id and d.market_id = g.market_id
				where g.market_id = :marketId and g.grant_id = :grantId and d.status = 'HELD'
				order by d.id
				""")
			.param("marketId", MarketScope.require())
			.param("grantId", grantId)
			.query(UUID.class)
			.list();
	}

	// --- Usage, for staff ---

	/** A code's held and applied uses and its applied total. */
	public record Usage(int held, int applied, BigDecimal discountApplied) {

	}

	@Transactional(propagation = Propagation.MANDATORY)
	public Map<UUID, Usage> usageOf(Collection<UUID> promotionIds) {
		Map<UUID, Usage> usage = new HashMap<>();
		if (promotionIds.isEmpty()) {
			return usage;
		}
		this.jdbc.sql("""
				select promotion_id,
				       count(*) filter (where status = 'HELD') as held,
				       count(*) filter (where status = 'APPLIED') as applied,
				       coalesce(sum(amount) filter (where status = 'APPLIED'), 0) as discount_applied
				from invoice_discounts
				where market_id = :marketId and promotion_id in (:ids)
				group by promotion_id
				""")
			.param("marketId", MarketScope.require())
			.param("ids", promotionIds)
			.query((rs, row) -> usage.put(rs.getObject("promotion_id", UUID.class),
					new Usage(rs.getInt("held"), rs.getInt("applied"), rs.getBigDecimal("discount_applied"))))
			.list();
		return usage;
	}

	// --- Code attempts (codeAttemptsPerHour) ---

	/**
	 * Counts one code attempt of the customer in the hour starting {@code windowStart}, in a
	 * transaction of its own (so a refused code still counts), deleting the customer's older hours.
	 * @return the attempts in that hour, this one included
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public int countCodeAttempt(UUID customerId, Instant windowStart) {
		UUID marketId = MarketScope.require();
		this.jdbc.sql("""
				delete from promotion_code_attempts
				where market_id = :marketId and customer_id = :customerId and window_start < :windowStart
				""")
			.param("marketId", marketId)
			.param("customerId", customerId)
			.param("windowStart", Timestamp.from(windowStart))
			.update();
		return this.jdbc.sql("""
				insert into promotion_code_attempts (market_id, customer_id, window_start, attempts)
				values (:marketId, :customerId, :windowStart, 1)
				on conflict (market_id, customer_id, window_start)
				do update set attempts = promotion_code_attempts.attempts + 1
				returning attempts
				""")
			.param("marketId", marketId)
			.param("customerId", customerId)
			.param("windowStart", Timestamp.from(windowStart))
			.query(Integer.class)
			.single();
	}

}
