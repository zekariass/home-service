package com.homeservice.api.administration.audit;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditChainAnchor;
import com.homeservice.api.administration.AuditChainVerification;
import com.homeservice.api.administration.AuditChainVerification.Kind;
import com.homeservice.api.administration.AuditChainVerification.Problem;
import com.homeservice.api.administration.AuditDetailsRedactor;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.administration.audit.AuditEntryHashing.HashedContent;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@link AuditLog} on the append-only {@code audit_log} table, with one hash chain per market.
 * <p>
 * <b>Concurrency.</b> {@link #append} first takes a PostgreSQL transaction-scoped advisory lock
 * for the chain ({@code pg_advisory_xact_lock(LOCK_CLASS, hashtext(chainKey))}), then reads the
 * chain's last entry and inserts the next one. The lock is held until the appending transaction
 * commits or rolls back, so the next append to that chain sees the committed last entry and links
 * to it, and a rolled-back append leaves no gap. Chains of different markets do not block each
 * other (except in the rare case of a {@code hashtext} collision, which only serialises them).
 * This relies on the default READ COMMITTED isolation, where each statement sees data committed
 * before it started. Under a stricter isolation level, or if the lock were ever bypassed, two
 * appends would claim the same sequence number and the {@code audit_log_chain_position} unique
 * constraint would make one of them fail: the chain can fail to grow, never fork. A transaction
 * appending to several chains must take them in the documented order (market chains by ascending
 * ID, then the platform chain), or two such transactions can deadlock.
 * <p>
 * Plain SQL rather than JPA (Design §15.3): entries are only inserted and read, and the advisory
 * lock is PostgreSQL-specific.
 */
@Service
class JdbcAuditLog implements AuditLog {

	/** First key of the advisory locks this class takes ('AUDT'), to keep them apart from others. */
	static final int LOCK_CLASS = 0x41554454;

	/** The logging MDC key set by the shared web layer's correlation ID filter. */
	static final String CORRELATION_ID_MDC_KEY = "correlationId";

	private static final TypeReference<LinkedHashMap<String, @Nullable Object>> DETAILS_TYPE = new TypeReference<>() {
	};

	/**
	 * Serialises details with sorted keys and without losing decimal precision (amounts stay
	 * {@code BigDecimal}). Kept separate from the application's mapper so that changes to the
	 * web layer's JSON settings never change what is audited.
	 */
	private static final JsonMapper DETAILS_MAPPER = JsonMapper.builder()
		.enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
		.enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final String COLUMNS = """
			id, chain_key, chain_seq, market_id, actor_type, actor_id, action, target_type, target_id,
			details::text as details, correlation_id, occurred_at, previous_hash, entry_hash""";

	private final JdbcClient jdbc;

	private final Clock clock;

	private final ObjectProvider<AuditDetailsRedactor> redactors;

	JdbcAuditLog(JdbcClient jdbc, Clock clock, ObjectProvider<AuditDetailsRedactor> redactors) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.redactors = redactors;
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public AuditEntry append(AuditRecord record) {
		Objects.requireNonNull(record, "record");
		requireCurrentMarketUnlessPlatform(record.marketId());
		String details = redactedDetails(record);
		String chainKey = chainKey(record.marketId());
		this.jdbc.sql("select pg_advisory_xact_lock(:lockClass, hashtext(:chainKey))")
			.param("lockClass", LOCK_CLASS)
			.param("chainKey", chainKey)
			.query((rs, rowNum) -> Boolean.TRUE)
			.single();
		Optional<ChainHead> head = this.jdbc
			.sql("select chain_seq, entry_hash from audit_log where chain_key = :chainKey order by chain_seq desc limit 1")
			.param("chainKey", chainKey)
			.query((rs, rowNum) -> new ChainHead(rs.getLong("chain_seq"), rs.getString("entry_hash")))
			.optional();
		long sequence = head.map(last -> last.sequence() + 1).orElse(1L);
		String previousHash = head.map(ChainHead::hash).orElse(AuditEntryHashing.GENESIS_HASH);
		Instant occurredAt = this.clock.instant().truncatedTo(ChronoUnit.MICROS);
		String correlationId = MDC.get(CORRELATION_ID_MDC_KEY);
		String hash = AuditEntryHashing.hash(new HashedContent(chainKey, sequence, previousHash, occurredAt,
				record.actor().type().name(), record.actor().id(), record.action(), record.targetType(),
				record.targetId(), record.marketId(), details, correlationId));
		return this.jdbc.sql("""
				insert into audit_log (id, chain_key, chain_seq, market_id, actor_type, actor_id, action, target_type,
				  target_id, details, correlation_id, occurred_at, previous_hash, entry_hash)
				values (:id, :chainKey, :sequence, :marketId, :actorType, :actorId, :action, :targetType,
				  :targetId, cast(:details as json), :correlationId, :occurredAt, :previousHash, :hash)
				returning\s""" + COLUMNS)
			.param("id", UuidV7.next())
			.param("chainKey", chainKey)
			.param("sequence", sequence)
			.param("marketId", record.marketId())
			.param("actorType", record.actor().type().name())
			.param("actorId", record.actor().id())
			.param("action", record.action())
			.param("targetType", record.targetType())
			.param("targetId", record.targetId())
			.param("details", details)
			.param("correlationId", correlationId)
			.param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC))
			.param("previousHash", previousHash)
			.param("hash", hash)
			.query(JdbcAuditLog::entry)
			.single();
	}

	@Override
	@Transactional(readOnly = true)
	public List<AuditEntry> entriesFor(@Nullable UUID marketId, String targetType, String targetId) {
		requireCurrentMarketUnlessPlatform(marketId);
		return this.jdbc.sql("select " + COLUMNS + """
				 from audit_log
				where target_type = :targetType and target_id = :targetId and chain_key = :chainKey
				order by chain_seq""")
			.param("targetType", targetType)
			.param("targetId", targetId)
			.param("chainKey", chainKey(marketId))
			.query(JdbcAuditLog::entry)
			.list();
	}

	@Override
	@Transactional(readOnly = true)
	public AuditChainVerification verifyChain(@Nullable UUID marketId, @Nullable AuditChainAnchor expected) {
		requireCurrentMarketUnlessPlatform(marketId);
		String chainKey = chainKey(marketId);
		long expectedSequence = 1;
		String expectedPreviousHash = AuditEntryHashing.GENESIS_HASH;
		try (Stream<AuditEntry> entries = this.jdbc
			.sql("select " + COLUMNS + " from audit_log where chain_key = :chainKey order by chain_seq")
			.param("chainKey", chainKey)
			.withFetchSize(500)
			.query(JdbcAuditLog::entry)
			.stream()) {
			Iterator<AuditEntry> iterator = entries.iterator();
			while (iterator.hasNext()) {
				AuditEntry entry = iterator.next();
				long checked = expectedSequence - 1;
				if (entry.sequence() != expectedSequence) {
					return broken(chainKey, checked, expectedPreviousHash, expectedSequence, Kind.MISSING_ENTRY,
							"Entry %d is missing: the chain goes from entry %d to entry %d".formatted(expectedSequence,
									expectedSequence - 1, entry.sequence()));
				}
				if (!entry.previousHash().equals(expectedPreviousHash)) {
					return broken(chainKey, checked, expectedPreviousHash, entry.sequence(), Kind.BROKEN_LINK,
							"Entry %d does not link to entry %d: its previous hash differs from that entry's hash"
								.formatted(entry.sequence(), entry.sequence() - 1));
				}
				if (!entry.hash().equals(recomputeHash(entry))) {
					return broken(chainKey, checked, expectedPreviousHash, entry.sequence(), Kind.CONTENT_MODIFIED,
							"Entry %d was modified: its content no longer matches its hash".formatted(entry.sequence()));
				}
				if (expected != null && entry.sequence() == expected.sequence() && !entry.hash().equals(expected.hash())) {
					return broken(chainKey, checked, expectedPreviousHash, entry.sequence(), Kind.ANCHOR_MISMATCH,
							"Entry %d differs from the anchor: the chain was rewritten up to it"
								.formatted(entry.sequence()));
				}
				expectedSequence++;
				expectedPreviousHash = entry.hash();
			}
		}
		long checked = expectedSequence - 1;
		String headHash = (checked > 0) ? expectedPreviousHash : null;
		if (expected != null && checked < expected.sequence()) {
			return new AuditChainVerification(chainKey, checked, headHash, new Problem(checked + 1, Kind.TRUNCATED,
					"The chain ends at entry %d, but the anchor records entry %d: entries were removed from its end"
						.formatted(checked, expected.sequence())));
		}
		return new AuditChainVerification(chainKey, checked, headHash, null);
	}

	private static AuditChainVerification broken(String chainKey, long checked, String lastGoodHash, long sequence,
			Kind kind, String description) {
		return new AuditChainVerification(chainKey, checked + 1, (checked > 0) ? lastGoodHash : null,
				new Problem(sequence, kind, description));
	}

	/**
	 * Published services work in the caller's market scope (AGENTS.md section 6) and never enter
	 * one, so a market a caller passes must be the current market; the platform chain
	 * ({@code null}) works with or without one. JdbcClient queries are not
	 * scoped by Hibernate, so this check and the {@code market_id} filter are what scope them.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException if there is no
	 * current market
	 * @throws IllegalStateException if {@code marketId} is not the current market
	 */
	private static void requireCurrentMarketUnlessPlatform(@Nullable UUID marketId) {
		if (marketId == null) {
			// The platform chain belongs to no market, so it needs no market scope.
			return;
		}
		UUID current = MarketScope.require();
		if (!current.equals(marketId)) {
			throw new IllegalStateException(
					"Market %s is not the current market %s: enter its MarketScope before the transaction starts"
						.formatted(marketId, current));
		}
	}

	private String redactedDetails(AuditRecord record) {
		Map<String, @Nullable Object> details = DETAILS_MAPPER.convertValue(record.details(), DETAILS_TYPE);
		for (AuditDetailsRedactor redactor : this.redactors.orderedStream().toList()) {
			details = Objects.requireNonNull(redactor.redact(record, details),
					() -> redactor.getClass().getName() + " returned null");
		}
		return DETAILS_MAPPER.writeValueAsString(details);
	}

	private static String chainKey(@Nullable UUID marketId) {
		return (marketId != null) ? marketId.toString() : PLATFORM_CHAIN;
	}

	private static String recomputeHash(AuditEntry entry) {
		return AuditEntryHashing.hash(new HashedContent(entry.chainKey(), entry.sequence(), entry.previousHash(),
				entry.occurredAt(), entry.actor().type().name(), entry.actor().id(), entry.action(), entry.targetType(),
				entry.targetId(), entry.marketId(), entry.details(), entry.correlationId()));
	}

	private static AuditEntry entry(ResultSet rs, int rowNum) throws SQLException {
		@Nullable OffsetDateTime occurredAt = rs.getObject("occurred_at", OffsetDateTime.class);
		return new AuditEntry(rs.getObject("id", UUID.class), rs.getString("chain_key"), rs.getLong("chain_seq"),
				rs.getObject("market_id", UUID.class),
				new Actor(ActorType.valueOf(rs.getString("actor_type")), rs.getString("actor_id")), rs.getString("action"),
				rs.getString("target_type"), rs.getString("target_id"), rs.getString("details"),
				rs.getString("correlation_id"), Objects.requireNonNull(occurredAt, "occurred_at").toInstant(),
				rs.getString("previous_hash"), rs.getString("entry_hash"));
	}

	private record ChainHead(long sequence, String hash) {

	}

}
