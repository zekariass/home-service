package com.homeservice.api.assignment.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The JDBC statements on provider time: the per-provider work locks and the time blocks (holds and
 * commitments) of {@code provider_time_blocks} (V20261225_2300). JDBC is not market-scoped, so every
 * statement binds {@code :marketId} from {@link MarketScope#require()}. Rows carry IDs, codes and
 * instants only.
 * <p>
 * The callers keep the lock order (assignment.yaml CONCURRENCY): {@link #lockProvider} (step 3)
 * before any statement that inserts or changes a provider's blocks (step 4).
 */
@Component
public class TimeBlockQueries {

	/** The most provider IDs one statement takes; callers with more read them in chunks. */
	public static final int MAX_IDS = 1_000;

	/** PostgreSQL's SQLSTATE for an exclusion-constraint violation. */
	private static final String EXCLUSION_VIOLATION = "23P01";

	/** The exclusion constraint that keeps a provider's active blocks apart (the migration). */
	static final String NO_OVERLAP = "provider_time_blocks_no_overlap";

	private static final String COLUMNS = """
			id, provider_id, kind, owner_type, owner_id, offer_version, starts_at, ends_at, buffer_minutes, blocked_until,
			active, hold_status, expires_at, ended_at, end_reason, version""";

	private final JdbcClient jdbc;

	TimeBlockQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * One block of provider time.
	 * @param holdStatus a hold's status name; {@code null} for a commitment
	 * @param expiresAt a hold's expiry; {@code null} for a commitment
	 */
	public record BlockRow(UUID id, UUID providerId, String kind, String ownerType, UUID ownerId,
			@Nullable Integer offerVersion, Instant startsAt, Instant endsAt, int bufferMinutes, Instant blockedUntil,
			boolean active, @Nullable String holdStatus, @Nullable Instant expiresAt, @Nullable Instant endedAt,
			@Nullable String endReason, long version) {

	}

	/** A new block to insert, active from now. */
	public record NewBlock(UUID providerId, String kind, String ownerType, UUID ownerId, @Nullable Integer offerVersion,
			Instant startsAt, Instant endsAt, int bufferMinutes, @Nullable String holdStatus,
			@Nullable Instant expiresAt) {

		public Instant blockedUntil() {
			return this.endsAt.plusSeconds(60L * this.bufferMinutes);
		}

	}

	/** Thrown by {@link #insert} when the exclusion constraint refuses the block (SQLSTATE 23P01). */
	public static class OverlapException extends RuntimeException {

		OverlapException(Throwable cause) {
			super("An active block of the provider overlaps the new block", cause);
		}

	}

	/**
	 * Takes the provider's work lock for the rest of the transaction ({@code SELECT ... FOR UPDATE}
	 * on its row, inserted the first time), so the caller's checks and writes of this provider's
	 * blocks are serialised with every other transaction's (CONCURRENCY, step 3).
	 */
	public void lockProvider(UUID providerId, Instant now) {
		UUID marketId = MarketScope.require();
		this.jdbc.sql("""
				insert into provider_work_locks (id, market_id, provider_id, created_at)
				values (:id, :marketId, :providerId, :now)
				on conflict (market_id, provider_id) do nothing""")
			.param("id", UuidV7.next())
			.param("marketId", marketId)
			.param("providerId", providerId)
			.param("now", at(now))
			.update();
		this.jdbc.sql("select id from provider_work_locks where market_id = :marketId and provider_id = :providerId for update")
			.param("marketId", marketId)
			.param("providerId", providerId)
			.query(UUID.class)
			.single();
	}

	/**
	 * Inserts a block. The caller holds the provider's lock.
	 * @throws OverlapException if an active block of the provider overlaps it; the transaction is
	 * then failed and must roll back
	 */
	public BlockRow insert(NewBlock block, Instant now) {
		UUID id = UuidV7.next();
		try {
			this.jdbc.sql("""
					insert into provider_time_blocks (id, market_id, provider_id, kind, owner_type, owner_id, offer_version,
					    starts_at, ends_at, buffer_minutes, blocked_until, active, hold_status, expires_at, version, created_at,
					    updated_at)
					values (:id, :marketId, :providerId, :kind, :ownerType, :ownerId, :offerVersion, :startsAt, :endsAt,
					    :bufferMinutes, :blockedUntil, true, :holdStatus, :expiresAt, 0, :now, :now)""")
				.param("id", id)
				.param("marketId", MarketScope.require())
				.param("providerId", block.providerId())
				.param("kind", block.kind())
				.param("ownerType", block.ownerType())
				.param("ownerId", block.ownerId())
				.param("offerVersion", block.offerVersion())
				.param("startsAt", at(block.startsAt()))
				.param("endsAt", at(block.endsAt()))
				.param("bufferMinutes", block.bufferMinutes())
				.param("blockedUntil", at(block.blockedUntil()))
				.param("holdStatus", block.holdStatus())
				.param("expiresAt", (block.expiresAt() != null) ? at(block.expiresAt()) : null)
				.param("now", at(now))
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			if (isExclusionViolation(ex)) {
				throw new OverlapException(ex);
			}
			throw ex;
		}
		return find(id).orElseThrow();
	}

	/**
	 * Whether the exception, or one of its causes, is PostgreSQL's violation of the blocks' exclusion
	 * constraint ({@value #NO_OVERLAP}); any other exclusion constraint is not an overlap.
	 */
	public static boolean isExclusionViolation(Throwable failure) {
		for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
			if (cause instanceof SQLException sql && EXCLUSION_VIOLATION.equals(sql.getSQLState())
					&& NO_OVERLAP.equals(constraintOf(sql))) {
				return true;
			}
		}
		return false;
	}

	/**
	 * {@code PSQLException.getServerErrorMessage().getConstraint()}, the name PostgreSQL reports in its
	 * own field. Called reflectively because the driver is a runtime-only dependency (as
	 * {@code shared.web.ConcurrentChanges} does); any other driver gives null.
	 */
	private static @Nullable String constraintOf(SQLException violation) {
		try {
			Object serverError = violation.getClass().getMethod("getServerErrorMessage").invoke(violation);
			if (serverError == null) {
				return null;
			}
			return (serverError.getClass().getMethod("getConstraint").invoke(serverError) instanceof String name)
					? name : null;
		}
		catch (ReflectiveOperationException ex) {
			return null;
		}
	}

	public Optional<BlockRow> find(UUID id) {
		return this.jdbc.sql("select " + COLUMNS + " from provider_time_blocks where market_id = :marketId and id = :id")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.query(TimeBlockQueries::row)
			.optional();
	}

	/** The hold of one booking offer version, if one was ever placed. */
	public Optional<BlockRow> findOfferVersionHold(UUID offerId, int offerVersion) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from provider_time_blocks
				where market_id = :marketId and owner_type = 'OFFER_VERSION' and owner_id = :offerId
				  and offer_version = :offerVersion""")
			.param("marketId", MarketScope.require())
			.param("offerId", offerId)
			.param("offerVersion", offerVersion)
			.query(TimeBlockQueries::row)
			.optional();
	}

	/** Every block of an owner, newest first. */
	public List<BlockRow> findByOwner(String ownerType, UUID ownerId) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from provider_time_blocks
				where market_id = :marketId and owner_type = :ownerType and owner_id = :ownerId
				order by created_at desc, id desc""")
			.param("marketId", MarketScope.require())
			.param("ownerType", ownerType)
			.param("ownerId", ownerId)
			.query(TimeBlockQueries::row)
			.list();
	}

	/**
	 * The provider's ACTIVE holds whose {@code expiresAt} is at or before {@code now}, by ID, locked.
	 * The caller holds the provider's lock.
	 */
	public List<BlockRow> findStaleHolds(UUID providerId, Instant now) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from provider_time_blocks
				where market_id = :marketId and provider_id = :providerId and hold_status = 'ACTIVE' and expires_at <= :now
				order by id
				for update""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("now", at(now))
			.query(TimeBlockQueries::row)
			.list();
	}

	/** The provider's first active block that overlaps {@code [from, to)}, if any. */
	public Optional<BlockRow> findOverlap(UUID providerId, Instant from, Instant to) {
		return this.jdbc.sql("select " + COLUMNS + """
				 from provider_time_blocks
				where market_id = :marketId and provider_id = :providerId and active
				  and period && tstzrange(:from, :to, '[)')
				order by starts_at, id
				limit 1""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("from", at(from))
			.param("to", at(to))
			.query(TimeBlockQueries::row)
			.optional();
	}

	/**
	 * Ends a hold: sets its status, makes it inactive, and records when and why, if its version is
	 * still {@code version}.
	 * @return whether the row was changed (false: another transaction changed it first)
	 */
	public boolean endHold(UUID id, long version, String status, @Nullable String reason, Instant now) {
		return this.jdbc.sql("""
				update provider_time_blocks
				   set active = false, hold_status = :status, ended_at = :now, end_reason = :reason,
				       version = version + 1, updated_at = :now
				 where market_id = :marketId and id = :id and version = :version and hold_status = 'ACTIVE'""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("version", version)
			.param("status", status)
			.param("reason", reason)
			.param("now", at(now))
			.update() == 1;
	}

	/**
	 * Moves an ACTIVE hold's expiry, if its version is still {@code version}: an assignment's
	 * candidate hold that becomes an offer is held until {@code respondBy}.
	 * @return whether the row was changed
	 */
	public boolean extendHold(UUID id, long version, Instant expiresAt, Instant now) {
		return this.jdbc.sql("""
				update provider_time_blocks set expires_at = :expiresAt, version = version + 1, updated_at = :now
				 where market_id = :marketId and id = :id and version = :version and hold_status = 'ACTIVE'""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("version", version)
			.param("expiresAt", at(expiresAt))
			.param("now", at(now))
			.update() == 1;
	}

	/**
	 * Ends an active commitment (its assignment was released), recording when and why.
	 * @return whether the row was changed
	 */
	public boolean endCommitment(UUID id, String reason, Instant now) {
		return this.jdbc.sql("""
				update provider_time_blocks
				   set active = false, ended_at = :now, end_reason = :reason, version = version + 1, updated_at = :now
				 where market_id = :marketId and id = :id and kind = 'COMMITMENT' and active""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("reason", reason)
			.param("now", at(now))
			.update() == 1;
	}

	/**
	 * The active blocks of these providers that overlap {@code [from, to)}, for the candidate search,
	 * leaving out holds whose {@code expiresAt} has passed (they are expired lazily at the
	 * provider's next block, and hold no time). Ordered by provider and start.
	 */
	public List<BlockRow> findActive(Collection<UUID> providerIds, Instant from, Instant to, Instant now) {
		List<BlockRow> rows = new ArrayList<>();
		List<UUID> ids = List.copyOf(providerIds);
		for (int start = 0; start < ids.size(); start += MAX_IDS) {
			rows.addAll(this.jdbc.sql("select " + COLUMNS + """
					 from provider_time_blocks
					where market_id = :marketId and provider_id in (:providerIds) and active
					  and period && tstzrange(:from, :to, '[)')
					  and not (hold_status = 'ACTIVE' and expires_at <= :now)
					order by provider_id, starts_at, id""")
				.param("marketId", MarketScope.require())
				.param("providerIds", ids.subList(start, Math.min(start + MAX_IDS, ids.size())))
				.param("from", at(from))
				.param("to", at(to))
				.param("now", at(now))
				.query(TimeBlockQueries::row)
				.list());
		}
		return rows;
	}

	private static BlockRow row(ResultSet rs, int rowNumber) throws SQLException {
		Integer offerVersion = (Integer) rs.getObject("offer_version");
		return new BlockRow(rs.getObject("id", UUID.class), rs.getObject("provider_id", UUID.class),
				rs.getString("kind"), rs.getString("owner_type"), rs.getObject("owner_id", UUID.class), offerVersion,
				instant(rs, "starts_at"), instant(rs, "ends_at"), rs.getInt("buffer_minutes"),
				instant(rs, "blocked_until"), rs.getBoolean("active"), rs.getString("hold_status"),
				nullableInstant(rs, "expires_at"), nullableInstant(rs, "ended_at"), rs.getString("end_reason"),
				rs.getLong("version"));
	}

	static OffsetDateTime at(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

	static Instant instant(ResultSet rs, String column) throws SQLException {
		return rs.getObject(column, OffsetDateTime.class).toInstant();
	}

	static @Nullable Instant nullableInstant(ResultSet rs, String column) throws SQLException {
		OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
		return (value != null) ? value.toInstant() : null;
	}

}
