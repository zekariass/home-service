package com.homeservice.api.ledger.persistence;

import static com.homeservice.api.ledger.persistence.JdbcSupport.instant;
import static com.homeservice.api.ledger.persistence.JdbcSupport.nullableUuid;
import static com.homeservice.api.ledger.persistence.JdbcSupport.string;
import static com.homeservice.api.ledger.persistence.JdbcSupport.utc;
import static com.homeservice.api.ledger.persistence.JdbcSupport.uuid;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.homeservice.api.ledger.NewPayoutMethod;
import com.homeservice.api.ledger.PayoutBatchStatus;
import com.homeservice.api.ledger.PayoutBatchView;
import com.homeservice.api.ledger.PayoutFailureCode;
import com.homeservice.api.ledger.PayoutItemStatus;
import com.homeservice.api.ledger.PayoutItemView;
import com.homeservice.api.ledger.PayoutMethodStatus;
import com.homeservice.api.ledger.PayoutMethodView;
import com.homeservice.api.markets.PayoutsSettings;
import com.homeservice.api.shared.money.Money;

/**
 * Payout methods, batches, items and the ledger's Idempotency-Keys. Every statement is restricted
 * to the market passed in, which callers take from {@code MarketScope.require()}.
 * <p>
 * <b>Account numbers.</b> {@code account_number} is read by exactly one statement,
 * {@link #bankFileLines}, which writes a bank file, and compared (never read) by
 * {@link #sameMethodInput}. Every other statement selects only its last four characters.
 * <p>
 * <b>Locks.</b> A batch is locked, then read ({@link #lockBatch}, the ledger's lock-then-read
 * pattern), and its items and their link rows are only changed under their batch's lock, so they
 * need no lock of their own. An earning or a tip share is taken by at most one item that is not
 * released: the unique indexes refuse a second one ({@link #insertItemEarning},
 * {@link #insertItemTip}), which is answered as a concurrent change.
 */
@Repository
public class PayoutJdbcRepository {

	private static final String METHOD_COLUMNS = """
			m.id, m.provider_id, m.status, m.channel_code, m.channel_kind, m.institution_code, m.account_name,
			  m.account_number_ending, m.created_at, m.usable_from, m.replaced_at, m.version""";

	private static final String BATCH_SELECT = """
			select b.id, b.reference, b.status, b.channel_code, b.channel_kind, b.period_end, b.currency, c.exponent,
			  b.created_by, b.created_at, b.decided_by, b.decided_at, b.decision_note, b.cancelled_by, b.cancelled_at,
			  b.cancellation_note, b.exported_by, b.exported_at, b.results_uploaded_by, b.results_uploaded_at,
			  b.started_at, b.completed_at, b.version, b.status_changed_at,
			  t.item_count, t.total, t.paid_count, t.paid_total, t.failed_count, t.failed_total
			from ledger_payout_batches b
			join currencies c on c.code = b.currency
			cross join lateral (
			  select count(*) as item_count, coalesce(sum(i.amount), 0) as total,
			    count(*) filter (where i.status = 'PAID') as paid_count,
			    coalesce(sum(i.amount) filter (where i.status = 'PAID'), 0) as paid_total,
			    count(*) filter (where i.status in ('FAILED', 'CANCELLED')) as failed_count,
			    coalesce(sum(i.amount) filter (where i.status in ('FAILED', 'CANCELLED')), 0) as failed_total
			  from ledger_payout_items i where i.batch_id = b.id and i.market_id = b.market_id) t""";

	private static final String ITEM_SELECT = """
			select i.id, i.reference, i.batch_id, i.provider_id, i.status, i.currency, c.exponent, i.amount,
			  i.earnings_amount, i.tips_amount, i.payout_method_id, m.channel_code, m.institution_code, m.account_name,
			  m.account_number_ending, i.channel_reference, i.created_at, i.sent_at, i.paid_at, i.failed_at,
			  i.failure_code, i.status_changed_at,
			  array(select e.earning_id from ledger_payout_item_earnings e
			        where e.item_id = i.id and e.market_id = i.market_id order by e.earning_id) as earning_ids,
			  array(select t.tip_share_id from ledger_payout_item_tips t
			        where t.item_id = i.id and t.market_id = i.market_id order by t.tip_transaction_id) as tip_share_ids
			from ledger_payout_items i
			join currencies c on c.code = i.currency
			join ledger_payout_methods m on m.id = i.payout_method_id and m.market_id = i.market_id""";

	private final JdbcClient jdbc;

	PayoutJdbcRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	// --- Idempotency-Keys ---

	/**
	 * Claims an Idempotency-Key for the record the request will create. A concurrent request with the
	 * same key waits here until the first one ends, then finds its committed row (or claims the key if
	 * the first one rolled back).
	 * @return whether it was claimed; {@code false} means an earlier request with the key created
	 * {@link #keyRecord its record}
	 */
	public boolean claimKey(UUID marketId, UUID callerId, String operation, String key, UUID recordId, Instant now) {
		return this.jdbc.sql("""
				insert into ledger_idempotency_keys (market_id, caller_id, operation, idempotency_key, record_id, created_at)
				values (:marketId, :callerId, :operation, :key, :recordId, :now)
				on conflict do nothing""")
			.param("marketId", marketId)
			.param("callerId", callerId)
			.param("operation", operation)
			.param("key", key)
			.param("recordId", recordId)
			.param("now", utc(now))
			.update() == 1;
	}

	/** The record an earlier request with the key created. */
	public Optional<UUID> keyRecord(UUID marketId, UUID callerId, String operation, String key) {
		return this.jdbc.sql("""
				select record_id from ledger_idempotency_keys
				where market_id = :marketId and caller_id = :callerId and operation = :operation
				  and idempotency_key = :key""")
			.param("marketId", marketId)
			.param("callerId", callerId)
			.param("operation", operation)
			.param("key", key)
			.query((rs, rowNum) -> uuid(rs, "record_id"))
			.optional();
	}

	// --- Payout methods ---

	/** The provider's ACTIVE method, locked until the transaction ends, then read. */
	public Optional<PayoutMethodView> lockActiveMethod(UUID marketId, UUID providerId) {
		List<UUID> locked = this.jdbc.sql("""
				select m.id from ledger_payout_methods m
				where m.market_id = :marketId and m.provider_id = :providerId and m.status = 'ACTIVE' for update""")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.query(UUID.class)
			.list();
		return locked.isEmpty() ? Optional.empty() : findMethod(marketId, locked.getFirst());
	}

	/**
	 * Inserts a provider's new ACTIVE method.
	 * @throws OptimisticLockingFailureException if another request made another method ACTIVE first
	 */
	public void insertMethod(UUID id, UUID marketId, UUID providerId, NewPayoutMethod method,
			PayoutsSettings.Kind kind, UUID createdBy, Instant usableFrom, Instant now) {
		try {
			this.jdbc.sql("""
					insert into ledger_payout_methods (id, market_id, provider_id, status, channel_code, channel_kind,
					  institution_code, account_name, account_number, account_number_ending, created_by, usable_from,
					  status_changed_at, version, created_at, updated_at)
					values (:id, :marketId, :providerId, 'ACTIVE', :channelCode, :kind, :institutionCode, :accountName,
					  :accountNumber, right(:accountNumber, 4), :createdBy, :usableFrom, :now, 0, :now, :now)""")
				.param("id", id)
				.param("marketId", marketId)
				.param("providerId", providerId)
				.param("channelCode", method.channelCode())
				.param("kind", kind.name())
				.param("institutionCode", method.institutionCode())
				.param("accountName", method.accountName())
				.param("accountNumber", method.accountNumber())
				.param("createdBy", createdBy)
				.param("usableFrom", utc(usableFrom))
				.param("now", utc(now))
				.update();
		}
		catch (DuplicateKeyException ex) {
			// The message names the index only: the statement's values are never logged.
			throw new OptimisticLockingFailureException("Another payout method became ACTIVE concurrently");
		}
	}

	/**
	 * Replaces an ACTIVE method (ACTIVE -replace-> REPLACED) if it still has {@code expectedVersion}.
	 * @return whether it was replaced
	 */
	public boolean replaceMethod(UUID marketId, UUID id, long expectedVersion, Instant now) {
		return this.jdbc.sql("""
				update ledger_payout_methods set status = 'REPLACED', replaced_at = :now, status_changed_at = :now,
				  version = version + 1, updated_at = :now
				where market_id = :marketId and id = :id and version = :expectedVersion and status = 'ACTIVE'""")
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedVersion", expectedVersion)
			.update() == 1;
	}

	public Optional<PayoutMethodView> findMethod(UUID marketId, UUID id) {
		return this.jdbc.sql("select " + METHOD_COLUMNS + " from ledger_payout_methods m where m.market_id = :marketId"
				+ " and m.id = :id")
			.param("marketId", marketId)
			.param("id", id)
			.query((rs, rowNum) -> method(rs))
			.optional();
	}

	/**
	 * Whether the method was added with exactly this input (an Idempotency-Key's retry), compared in
	 * the database, so the stored account number is never read.
	 */
	public boolean sameMethodInput(UUID marketId, UUID id, UUID providerId, NewPayoutMethod input) {
		return this.jdbc.sql("""
				select count(*) from ledger_payout_methods
				where market_id = :marketId and id = :id and provider_id = :providerId and channel_code = :channelCode
				  and institution_code is not distinct from :institutionCode and account_name = :accountName
				  and account_number = :accountNumber""")
			.param("marketId", marketId)
			.param("id", id)
			.param("providerId", providerId)
			.param("channelCode", input.channelCode())
			.param("institutionCode", input.institutionCode())
			.param("accountName", input.accountName())
			.param("accountNumber", input.accountNumber())
			.query(Long.class)
			.single() == 1;
	}

	/** One page of the provider's methods, newest first (so the ACTIVE one, always the newest, first). */
	public List<PayoutMethodView> methodsPage(UUID marketId, UUID providerId, @Nullable Instant afterCreatedAt,
			@Nullable UUID afterId, int limit) {
		StringBuilder sql = new StringBuilder("select ").append(METHOD_COLUMNS)
			.append(" from ledger_payout_methods m where m.market_id = :marketId and m.provider_id = :providerId");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", marketId);
		params.put("providerId", providerId);
		if (afterCreatedAt != null && afterId != null) {
			sql.append(" and (m.created_at, m.id) < (:afterAt, :afterId)");
			params.put("afterAt", utc(afterCreatedAt));
			params.put("afterId", afterId);
		}
		sql.append(" order by m.created_at desc, m.id desc limit :limit");
		params.put("limit", limit);
		return this.jdbc.sql(sql.toString()).params(params).query((rs, rowNum) -> method(rs)).list();
	}

	/**
	 * The providers whose ACTIVE method is on the channel and usable at {@code now} (cooling-off
	 * passed), with that method's ID, by provider ID.
	 */
	public Map<UUID, UUID> usableMethods(UUID marketId, String channelCode, Instant now) {
		Map<UUID, UUID> methods = new LinkedHashMap<>();
		this.jdbc.sql("""
				select provider_id, id from ledger_payout_methods
				where market_id = :marketId and status = 'ACTIVE' and channel_code = :channelCode
				  and usable_from <= :now
				order by provider_id""")
			.param("marketId", marketId)
			.param("channelCode", channelCode)
			.param("now", utc(now))
			.query((rs, rowNum) -> Map.entry(uuid(rs, "provider_id"), uuid(rs, "id")))
			.list()
			.forEach(entry -> methods.put(entry.getKey(), entry.getValue()));
		return methods;
	}

	// --- What a batch can take ---

	/**
	 * The providers' AVAILABLE earnings in the currency whose work was completed before
	 * {@code before}, with no open hold and no reversal waiting, at most {@code perProvider} per
	 * provider, the oldest first: IDs by provider. Read without locks: the caller locks and checks
	 * them again.
	 */
	public Map<UUID, List<UUID>> availableEarnings(UUID marketId, Collection<UUID> providerIds, String currency,
			Instant before, int perProvider) {
		Map<UUID, List<UUID>> earnings = new LinkedHashMap<>();
		if (providerIds.isEmpty()) {
			return earnings;
		}
		this.jdbc.sql("""
				select provider_id, id from (
				  select le.provider_id, le.id,
				    row_number() over (partition by le.provider_id order by le.work_completed_at, le.id) as n
				  from ledger_earnings le
				  where le.market_id = :marketId and le.provider_id in (:providerIds) and le.currency = :currency
				    and le.status = 'AVAILABLE' and le.work_completed_at < :before
				    and not exists (select 1 from ledger_earning_holds h
				                    where h.earning_id = le.id and h.market_id = le.market_id and h.released_at is null)
				    and not exists (select 1 from ledger_earning_reversals r
				                    where r.earning_id = le.id and r.market_id = le.market_id
				                      and r.status = 'PENDING_APPROVAL')
				) ranked
				where n <= :perProvider
				order by provider_id, n""")
			.param("marketId", marketId)
			.param("providerIds", List.copyOf(providerIds))
			.param("currency", currency)
			.param("before", utc(before))
			.param("perProvider", perProvider)
			.query((rs, rowNum) -> Map.entry(uuid(rs, "provider_id"), uuid(rs, "id")))
			.list()
			.forEach(entry -> earnings.computeIfAbsent(entry.getKey(), provider -> new ArrayList<>()).add(entry.getValue()));
		return earnings;
	}

	/**
	 * The tip shares owed to the providers in the currency: the tips credited to their tip accounts
	 * ({@code tip-received}) before {@code before} that no PENDING, SENT or PAID item pays, at most
	 * {@code perProvider} per provider, the oldest first.
	 */
	public Map<UUID, List<OwedTip>> owedTips(UUID marketId, Collection<UUID> providerIds, String currency, int exponent,
			Instant before, int perProvider) {
		Map<UUID, List<OwedTip>> tips = new LinkedHashMap<>();
		if (providerIds.isEmpty()) {
			return tips;
		}
		this.jdbc.sql("""
				select holder_id, id, reference_id, amount from (
				  select a.holder_id, t.id, t.reference_id, e.amount,
				    row_number() over (partition by a.holder_id order by t.posted_at, t.id) as n
				  from ledger_transactions t
				  join ledger_entries e on e.transaction_id = t.id and e.market_id = t.market_id
				  join ledger_accounts a on a.id = e.account_id and a.market_id = e.market_id
				  where t.market_id = :marketId and t.posting_rule = 'tip-received' and e.side = 'CREDIT'
				    and a.account_type = 'TIPS_PAYABLE' and a.holder_id in (:providerIds) and a.currency = :currency
				    and t.posted_at < :before
				    and not exists (select 1 from ledger_payout_item_tips pt
				                    where pt.tip_transaction_id = t.id and pt.market_id = t.market_id
				                      and pt.released_at is null)
				) ranked
				where n <= :perProvider
				order by holder_id, n""")
			.param("marketId", marketId)
			.param("providerIds", List.copyOf(providerIds))
			.param("currency", currency)
			.param("before", utc(before))
			.param("perProvider", perProvider)
			.query((rs, rowNum) -> new OwedTip(uuid(rs, "holder_id"), uuid(rs, "id"), uuid(rs, "reference_id"),
					JdbcSupport.money(rs, "amount", currency, exponent)))
			.list()
			.forEach(tip -> tips.computeIfAbsent(tip.providerId(), provider -> new ArrayList<>()).add(tip));
		return tips;
	}

	/**
	 * A tip share owed to a provider.
	 * @param transactionId its {@code tip-received} ledger transaction
	 * @param tipShareId the tip share it was posted for
	 */
	public record OwedTip(UUID providerId, UUID transactionId, UUID tipShareId, Money amount) {

		@Override
		public String toString() {
			return "OwedTip[transactionId=" + this.transactionId + "]";
		}

	}

	// --- Batches ---

	public boolean batchReferenceTaken(UUID marketId, String reference) {
		return this.jdbc.sql("""
				select exists (select 1 from ledger_payout_batches where market_id = :marketId and reference = :reference)
				  or exists (select 1 from ledger_payout_items where market_id = :marketId and reference = :reference)""")
			.param("marketId", marketId)
			.param("reference", reference)
			.query(Boolean.class)
			.single();
	}

	public void insertBatch(UUID id, UUID marketId, String reference, String channelCode, PayoutsSettings.Kind kind,
			LocalDate periodEnd, String currency, UUID createdBy, Instant now) {
		this.jdbc.sql("""
				insert into ledger_payout_batches (id, market_id, reference, status, channel_code, channel_kind, period_end,
				  currency, created_by, status_changed_at, version, created_at, updated_at)
				values (:id, :marketId, :reference, 'PENDING_APPROVAL', :channelCode, :kind, :periodEnd, :currency,
				  :createdBy, :now, 0, :now, :now)""")
			.param("id", id)
			.param("marketId", marketId)
			.param("reference", reference)
			.param("channelCode", channelCode)
			.param("kind", kind.name())
			.param("periodEnd", periodEnd)
			.param("currency", currency)
			.param("createdBy", createdBy)
			.param("now", utc(now))
			.update();
	}

	/**
	 * The batch, locked until the transaction ends, then read in a new statement (so its totals are
	 * those committed before the lock was granted).
	 */
	public Optional<PayoutBatchView> lockBatch(UUID marketId, UUID id) {
		boolean locked = !this.jdbc.sql("select id from ledger_payout_batches where market_id = :marketId and id = :id"
				+ " for update")
			.param("marketId", marketId)
			.param("id", id)
			.query(UUID.class)
			.list()
			.isEmpty();
		return locked ? findBatch(marketId, id) : Optional.empty();
	}

	public Optional<PayoutBatchView> findBatch(UUID marketId, UUID id) {
		return this.jdbc.sql(BATCH_SELECT + " where b.market_id = :marketId and b.id = :id")
			.param("marketId", marketId)
			.param("id", id)
			.query((rs, rowNum) -> batch(rs))
			.optional();
	}

	/** One page of the market's batches, newest first, matching every filter given. */
	public List<PayoutBatchView> batchesPage(UUID marketId, Set<PayoutBatchStatus> statuses,
			@Nullable String channelCode, @Nullable Instant afterCreatedAt, @Nullable UUID afterId, int limit) {
		StringBuilder sql = new StringBuilder(BATCH_SELECT).append(" where b.market_id = :marketId");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", marketId);
		if (!statuses.isEmpty()) {
			sql.append(" and b.status in (:statuses)");
			params.put("statuses", statuses.stream().map(Enum::name).toList());
		}
		if (channelCode != null) {
			sql.append(" and b.channel_code = :channelCode");
			params.put("channelCode", channelCode);
		}
		if (afterCreatedAt != null && afterId != null) {
			sql.append(" and (b.created_at, b.id) < (:afterAt, :afterId)");
			params.put("afterAt", utc(afterCreatedAt));
			params.put("afterId", afterId);
		}
		sql.append(" order by b.created_at desc, b.id desc limit :limit");
		params.put("limit", limit);
		return this.jdbc.sql(sql.toString()).params(params).query((rs, rowNum) -> batch(rs)).list();
	}

	/** The checker's decision: PENDING_APPROVAL to APPROVED or REJECTED. */
	public boolean decideBatch(UUID marketId, UUID id, long expectedVersion, PayoutBatchStatus status, UUID decidedBy,
			@Nullable String note, Instant now) {
		return this.jdbc.sql("""
				update ledger_payout_batches set status = :status, decided_by = :decidedBy, decided_at = :now,
				  decision_note = :note, status_changed_at = :now, version = version + 1, updated_at = :now
				where market_id = :marketId and id = :id and version = :expectedVersion""")
			.param("status", status.name())
			.param("decidedBy", decidedBy)
			.param("note", note)
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedVersion", expectedVersion)
			.update() == 1;
	}

	/** APPROVED to CANCELLED, with the note. */
	public boolean cancelBatch(UUID marketId, UUID id, long expectedVersion, UUID cancelledBy, String note,
			Instant now) {
		return this.jdbc.sql("""
				update ledger_payout_batches set status = 'CANCELLED', cancelled_by = :cancelledBy, cancelled_at = :now,
				  cancellation_note = :note, status_changed_at = :now, version = version + 1, updated_at = :now
				where market_id = :marketId and id = :id and version = :expectedVersion""")
			.param("cancelledBy", cancelledBy)
			.param("note", note)
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedVersion", expectedVersion)
			.update() == 1;
	}

	/** APPROVED to PROCESSING at the first export of the bank file, recording the exporter. */
	public boolean startBatchByExport(UUID marketId, UUID id, long expectedVersion, UUID exportedBy, Instant now) {
		return this.jdbc.sql("""
				update ledger_payout_batches set status = 'PROCESSING', started_at = :now, exported_by = :exportedBy,
				  exported_at = :now, status_changed_at = :now, version = version + 1, updated_at = :now
				where market_id = :marketId and id = :id and version = :expectedVersion""")
			.param("exportedBy", exportedBy)
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedVersion", expectedVersion)
			.update() == 1;
	}

	/** Records a result upload and, when its last item became final, the batch's completion. */
	public boolean recordResults(UUID marketId, UUID id, long expectedVersion, UUID uploadedBy, boolean completed,
			Instant now) {
		return this.jdbc.sql("""
				update ledger_payout_batches set results_uploaded_by = :uploadedBy, results_uploaded_at = :now,
				  status = case when :completed then 'COMPLETED' else status end,
				  completed_at = case when :completed then :now else completed_at end,
				  status_changed_at = case when :completed then :now else status_changed_at end,
				  version = version + 1, updated_at = :now
				where market_id = :marketId and id = :id and version = :expectedVersion""")
			.param("uploadedBy", uploadedBy)
			.param("completed", completed)
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedVersion", expectedVersion)
			.update() == 1;
	}

	// --- Items ---

	public void insertItem(UUID id, UUID marketId, UUID batchId, String reference, UUID providerId,
			UUID payoutMethodId, Money earnings, Money tips, Instant now) {
		this.jdbc.sql("""
				insert into ledger_payout_items (id, market_id, batch_id, reference, provider_id, payout_method_id,
				  status, currency, earnings_amount, tips_amount, amount, status_changed_at, version, created_at,
				  updated_at)
				values (:id, :marketId, :batchId, :reference, :providerId, :payoutMethodId, 'PENDING', :currency,
				  :earnings, :tips, :amount, :now, 0, :now, :now)""")
			.param("id", id)
			.param("marketId", marketId)
			.param("batchId", batchId)
			.param("reference", reference)
			.param("providerId", providerId)
			.param("payoutMethodId", payoutMethodId)
			.param("currency", earnings.currency())
			.param("earnings", earnings.amount())
			.param("tips", tips.amount())
			.param("amount", earnings.plus(tips).amount())
			.param("now", utc(now))
			.update();
	}

	/**
	 * Links an earning to the item that pays it.
	 * @throws OptimisticLockingFailureException if another PENDING, SENT or PAID item pays it
	 */
	public void insertItemEarning(UUID itemId, UUID earningId, UUID marketId, Money net) {
		try {
			this.jdbc.sql("""
					insert into ledger_payout_item_earnings (item_id, earning_id, market_id, net_amount)
					values (:itemId, :earningId, :marketId, :net)""")
				.param("itemId", itemId)
				.param("earningId", earningId)
				.param("marketId", marketId)
				.param("net", net.amount())
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw new OptimisticLockingFailureException("Earning " + earningId + " was taken by another payout item");
		}
	}

	/**
	 * Links a tip share to the item that pays it.
	 * @throws OptimisticLockingFailureException if another PENDING, SENT or PAID item pays it (two
	 * makers at once: the unique index refuses the second)
	 */
	public void insertItemTip(UUID itemId, OwedTip tip, UUID marketId) {
		try {
			this.jdbc.sql("""
					insert into ledger_payout_item_tips (item_id, tip_transaction_id, tip_share_id, market_id, amount)
					values (:itemId, :transactionId, :tipShareId, :marketId, :amount)""")
				.param("itemId", itemId)
				.param("transactionId", tip.transactionId())
				.param("tipShareId", tip.tipShareId())
				.param("marketId", marketId)
				.param("amount", tip.amount().amount())
				.update();
		}
		catch (DuplicateKeyException ex) {
			throw new OptimisticLockingFailureException(
					"Tip transaction " + tip.transactionId() + " was taken by another payout item");
		}
	}

	/** Every item of the batch, by ID. */
	public List<PayoutItemView> itemsOfBatch(UUID marketId, UUID batchId) {
		return this.jdbc.sql(ITEM_SELECT + " where i.market_id = :marketId and i.batch_id = :batchId order by i.id")
			.param("marketId", marketId)
			.param("batchId", batchId)
			.query((rs, rowNum) -> item(rs))
			.list();
	}

	/** One page of the batch's items, by ID, matching the states given. */
	public List<PayoutItemView> itemsPage(UUID marketId, UUID batchId, Set<PayoutItemStatus> statuses,
			@Nullable UUID afterId, int limit) {
		StringBuilder sql = new StringBuilder(ITEM_SELECT)
			.append(" where i.market_id = :marketId and i.batch_id = :batchId");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", marketId);
		params.put("batchId", batchId);
		if (!statuses.isEmpty()) {
			sql.append(" and i.status in (:statuses)");
			params.put("statuses", statuses.stream().map(Enum::name).toList());
		}
		if (afterId != null) {
			sql.append(" and i.id > :afterId");
			params.put("afterId", afterId);
		}
		sql.append(" order by i.id limit :limit");
		params.put("limit", limit);
		return this.jdbc.sql(sql.toString()).params(params).query((rs, rowNum) -> item(rs)).list();
	}

	/**
	 * One page of a provider's items of batches that were APPROVED (never of a batch waiting for
	 * approval or rejected), newest first, matching the states given.
	 */
	public List<PayoutItemView> providerItemsPage(UUID marketId, UUID providerId, Set<PayoutItemStatus> statuses,
			@Nullable Instant afterCreatedAt, @Nullable UUID afterId, int limit) {
		StringBuilder sql = new StringBuilder(ITEM_SELECT).append("""
				 join ledger_payout_batches b on b.id = i.batch_id and b.market_id = i.market_id
				where i.market_id = :marketId and i.provider_id = :providerId
				  and b.status in ('APPROVED', 'PROCESSING', 'COMPLETED', 'CANCELLED')""");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", marketId);
		params.put("providerId", providerId);
		if (!statuses.isEmpty()) {
			sql.append(" and i.status in (:statuses)");
			params.put("statuses", statuses.stream().map(Enum::name).toList());
		}
		if (afterCreatedAt != null && afterId != null) {
			sql.append(" and (i.created_at, i.id) < (:afterAt, :afterId)");
			params.put("afterAt", utc(afterCreatedAt));
			params.put("afterId", afterId);
		}
		sql.append(" order by i.created_at desc, i.id desc limit :limit");
		params.put("limit", limit);
		return this.jdbc.sql(sql.toString()).params(params).query((rs, rowNum) -> item(rs)).list();
	}

	/**
	 * Moves an item from {@code from} to {@code status}, stamping the state's time, and keeps the
	 * bank's reference and the failure code given. Items change only under their batch's lock.
	 * @return whether it was updated (it was still in {@code from})
	 */
	public boolean updateItemStatus(UUID marketId, UUID id, PayoutItemStatus from, PayoutItemStatus status,
			@Nullable String channelReference, @Nullable PayoutFailureCode failureCode, Instant now) {
		return this.jdbc.sql("""
				update ledger_payout_items set status = :status,
				  sent_at = case when :status = 'SENT' then :now else sent_at end,
				  paid_at = case when :status = 'PAID' then :now else paid_at end,
				  failed_at = case when :status = 'FAILED' then :now else failed_at end,
				  failure_code = coalesce(:failureCode, failure_code),
				  channel_reference = coalesce(:channelReference, channel_reference),
				  status_changed_at = :now, version = version + 1, updated_at = :now
				where market_id = :marketId and id = :id and status = :from""")
			.param("status", status.name())
			.param("failureCode", (failureCode != null) ? failureCode.name() : null)
			.param("channelReference", channelReference)
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("id", id)
			.param("from", from.name())
			.update() == 1;
	}

	/** Releases an item's earnings and tip shares (it became FAILED or CANCELLED), so another item may take them. */
	public void releaseItem(UUID marketId, UUID itemId, Instant now) {
		this.jdbc.sql("""
				update ledger_payout_item_earnings set released_at = :now
				where market_id = :marketId and item_id = :itemId and released_at is null""")
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("itemId", itemId)
			.update();
		this.jdbc.sql("""
				update ledger_payout_item_tips set released_at = :now
				where market_id = :marketId and item_id = :itemId and released_at is null""")
			.param("now", utc(now))
			.param("marketId", marketId)
			.param("itemId", itemId)
			.update();
	}

	/**
	 * The lines of the batch's bank file: its SENT items with their destinations, by reference. The
	 * only statement that reads a full account number.
	 */
	public List<BankLine> bankFileLines(UUID marketId, UUID batchId) {
		return this.jdbc.sql("""
				select i.reference, m.account_name, m.account_number, m.institution_code, i.amount, i.currency, c.exponent
				from ledger_payout_items i
				join ledger_payout_methods m on m.id = i.payout_method_id and m.market_id = i.market_id
				join currencies c on c.code = i.currency
				where i.market_id = :marketId and i.batch_id = :batchId and i.status = 'SENT'
				order by i.reference""")
			.param("marketId", marketId)
			.param("batchId", batchId)
			.query((rs, rowNum) -> new BankLine(string(rs, "reference"), string(rs, "account_name"),
					string(rs, "account_number"), rs.getString("institution_code"),
					JdbcSupport.money(rs, "amount", string(rs, "currency"), rs.getInt("exponent"))))
			.list();
	}

	/** One line of a bank file. Never logged: it holds the full account number. */
	public record BankLine(String reference, String accountName, String accountNumber, @Nullable String institutionCode,
			Money amount) {

		@Override
		public String toString() {
			return "BankLine[reference=" + this.reference + "]";
		}

	}

	// --- Statements and balances ---

	/** The provider's PAID items in one currency paid in {@code [from, to)} (both optional), in the order paid. */
	public List<PaidItem> paidItems(UUID marketId, UUID providerId, String currency, int exponent,
			@Nullable Instant from, @Nullable Instant to) {
		StringBuilder sql = new StringBuilder("""
				select id, paid_at, amount from ledger_payout_items
				where market_id = :marketId and provider_id = :providerId and currency = :currency and status = 'PAID'""");
		Map<String, Object> params = new LinkedHashMap<>();
		params.put("marketId", marketId);
		params.put("providerId", providerId);
		params.put("currency", currency);
		if (from != null) {
			sql.append(" and paid_at >= :from");
			params.put("from", utc(from));
		}
		if (to != null) {
			sql.append(" and paid_at < :to");
			params.put("to", utc(to));
		}
		sql.append(" order by paid_at, id");
		return this.jdbc.sql(sql.toString())
			.params(params)
			.query((rs, rowNum) -> new PaidItem(uuid(rs, "id"), instant(rs, "paid_at"),
					JdbcSupport.money(rs, "amount", currency, exponent)))
			.list();
	}

	/** A PAID item, as a pay statement lists it. */
	public record PaidItem(UUID id, Instant paidAt, Money amount) {

		@Override
		public String toString() {
			return "PaidItem[id=" + this.id + "]";
		}

	}

	/** The tips the provider's PAID items paid out in one currency, at the currency's exponent. */
	public Money paidTips(UUID marketId, UUID providerId, String currency, int exponent) {
		BigDecimal paid = this.jdbc.sql("""
				select coalesce(sum(tips_amount), 0) from ledger_payout_items
				where market_id = :marketId and provider_id = :providerId and currency = :currency and status = 'PAID'""")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.param("currency", currency)
			.query(BigDecimal.class)
			.single();
		return Money.of(paid.setScale(exponent, RoundingMode.UNNECESSARY), currency);
	}

	// --- Mapping ---

	private static PayoutMethodView method(ResultSet rs) throws SQLException {
		return new PayoutMethodView(uuid(rs, "id"), uuid(rs, "provider_id"),
				PayoutMethodStatus.valueOf(string(rs, "status")), string(rs, "channel_code"),
				PayoutsSettings.Kind.valueOf(string(rs, "channel_kind")), rs.getString("institution_code"),
				string(rs, "account_name"), string(rs, "account_number_ending"), instant(rs, "created_at"),
				instant(rs, "usable_from"), nullableInstant(rs, "replaced_at"), rs.getLong("version"));
	}

	private static PayoutBatchView batch(ResultSet rs) throws SQLException {
		String currency = string(rs, "currency");
		int exponent = rs.getInt("exponent");
		return new PayoutBatchView(uuid(rs, "id"), string(rs, "reference"),
				PayoutBatchStatus.valueOf(string(rs, "status")), string(rs, "channel_code"),
				PayoutsSettings.Kind.valueOf(string(rs, "channel_kind")), rs.getObject("period_end", LocalDate.class),
				currency, rs.getInt("item_count"), JdbcSupport.money(rs, "total", currency, exponent),
				rs.getInt("paid_count"), JdbcSupport.money(rs, "paid_total", currency, exponent),
				rs.getInt("failed_count"), JdbcSupport.money(rs, "failed_total", currency, exponent),
				uuid(rs, "created_by"), instant(rs, "created_at"), nullableUuid(rs, "decided_by"),
				nullableInstant(rs, "decided_at"), rs.getString("decision_note"), nullableUuid(rs, "cancelled_by"),
				nullableInstant(rs, "cancelled_at"), rs.getString("cancellation_note"), nullableUuid(rs, "exported_by"),
				nullableInstant(rs, "exported_at"), nullableUuid(rs, "results_uploaded_by"),
				nullableInstant(rs, "results_uploaded_at"), nullableInstant(rs, "started_at"),
				nullableInstant(rs, "completed_at"), rs.getLong("version"), instant(rs, "status_changed_at"));
	}

	private static PayoutItemView item(ResultSet rs) throws SQLException {
		String currency = string(rs, "currency");
		int exponent = rs.getInt("exponent");
		String failureCode = rs.getString("failure_code");
		return new PayoutItemView(uuid(rs, "id"), string(rs, "reference"), uuid(rs, "batch_id"),
				uuid(rs, "provider_id"), PayoutItemStatus.valueOf(string(rs, "status")),
				JdbcSupport.money(rs, "amount", currency, exponent),
				JdbcSupport.money(rs, "earnings_amount", currency, exponent),
				JdbcSupport.money(rs, "tips_amount", currency, exponent), uuids(rs.getArray("earning_ids")),
				uuids(rs.getArray("tip_share_ids")), uuid(rs, "payout_method_id"), string(rs, "channel_code"),
				rs.getString("institution_code"), string(rs, "account_name"), string(rs, "account_number_ending"),
				rs.getString("channel_reference"), instant(rs, "created_at"), nullableInstant(rs, "sent_at"),
				nullableInstant(rs, "paid_at"), nullableInstant(rs, "failed_at"),
				(failureCode != null) ? PayoutFailureCode.valueOf(failureCode) : null, instant(rs, "status_changed_at"));
	}

	private static List<UUID> uuids(@Nullable Array array) throws SQLException {
		if (array == null) {
			return List.of();
		}
		Object[] values = (Object[]) array.getArray();
		return Arrays.stream(values).map(value -> (UUID) value).toList();
	}

	private static @Nullable Instant nullableInstant(ResultSet rs, String column) throws SQLException {
		OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
		return (value != null) ? value.toInstant() : null;
	}

}
