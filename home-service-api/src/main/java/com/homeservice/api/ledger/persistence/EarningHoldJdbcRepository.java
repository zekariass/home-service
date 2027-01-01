package com.homeservice.api.ledger.persistence;

import static com.homeservice.api.ledger.persistence.JdbcSupport.instant;
import static com.homeservice.api.ledger.persistence.JdbcSupport.nullableUuid;
import static com.homeservice.api.ledger.persistence.JdbcSupport.string;
import static com.homeservice.api.ledger.persistence.JdbcSupport.utc;
import static com.homeservice.api.ledger.persistence.JdbcSupport.uuid;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.homeservice.api.ledger.EarningHoldKind;
import com.homeservice.api.ledger.EarningHoldView;
import com.homeservice.api.ledger.EarningReversalStatus;
import com.homeservice.api.ledger.EarningReversalView;
import com.homeservice.api.ledger.LedgerReference;

/**
 * The holds on earnings and the requests to reverse them. Every statement is restricted to the
 * market passed in. Callers lock the earning first (the ledger's lock order), so these rows change
 * only under the earning's lock.
 */
@Repository
public class EarningHoldJdbcRepository {

	private static final String HOLD = """
			select id, earning_id, kind, reference_type, reference_id, reason, placed_by, placed_at
			from ledger_earning_holds""";

	private static final String REVERSAL = """
			select id, earning_id, status, reason, requested_by, requested_at, decided_by, decided_at, note, version
			from ledger_earning_reversals""";

	private final JdbcClient jdbc;

	EarningHoldJdbcRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	// Holds

	public void insertStaffHold(UUID id, UUID marketId, UUID earningId, String reason, UUID placedBy, Instant now) {
		this.jdbc.sql("""
				insert into ledger_earning_holds (id, market_id, earning_id, kind, reason, placed_by, placed_at, version,
				  created_at, updated_at)
				values (:id, :marketId, :earningId, 'STAFF', :reason, :placedBy, :now, 0, :now, :now)""")
			.param("id", id)
			.param("marketId", marketId)
			.param("earningId", earningId)
			.param("reason", reason)
			.param("placedBy", placedBy)
			.param("now", utc(now))
			.update();
	}

	/** @return whether it was placed; {@code false} if the record already holds the earning */
	public boolean insertRecordHold(UUID id, UUID marketId, UUID earningId, LedgerReference holder, Instant now) {
		return this.jdbc.sql("""
				insert into ledger_earning_holds (id, market_id, earning_id, kind, reference_type, reference_id, placed_at,
				  version, created_at, updated_at)
				values (:id, :marketId, :earningId, 'RECORD', :type, :referenceId, :now, 0, :now, :now)
				on conflict (earning_id, reference_type, reference_id) where kind = 'RECORD' and released_at is null
				do nothing""")
			.param("id", id)
			.param("marketId", marketId)
			.param("earningId", earningId)
			.param("type", holder.type())
			.param("referenceId", holder.id())
			.param("now", utc(now))
			.update() == 1;
	}

	/** The earning's open holds, oldest first. */
	public List<EarningHoldView> openHolds(UUID marketId, UUID earningId) {
		return this.jdbc.sql(HOLD + "\n" + """
				 where market_id = :marketId and earning_id = :earningId and released_at is null
				order by placed_at, id""")
			.param("marketId", marketId)
			.param("earningId", earningId)
			.query((rs, rowNum) -> hold(rs))
			.list();
	}

	/** The earnings an open hold of this record is on, in ascending ID order. */
	public List<UUID> earningsHeldBy(UUID marketId, LedgerReference holder) {
		return this.jdbc.sql("""
				select distinct earning_id from ledger_earning_holds
				where market_id = :marketId and kind = 'RECORD' and reference_type = :type and reference_id = :id
				  and released_at is null
				order by earning_id""")
			.param("marketId", marketId)
			.param("type", holder.type())
			.param("id", holder.id())
			.query((rs, rowNum) -> uuid(rs, "earning_id"))
			.list();
	}

	/**
	 * Releases the earning's open STAFF hold.
	 * @return whether there was one
	 */
	public boolean releaseStaffHold(UUID marketId, UUID earningId, String releasedBy, @Nullable String note,
			Instant now) {
		return this.jdbc.sql("""
				update ledger_earning_holds
				set released_at = :now, released_by = :releasedBy, release_note = :note, version = version + 1,
				  updated_at = :now
				where market_id = :marketId and earning_id = :earningId and kind = 'STAFF' and released_at is null""")
			.param("now", utc(now))
			.param("releasedBy", releasedBy)
			.param("note", note)
			.param("marketId", marketId)
			.param("earningId", earningId)
			.update() == 1;
	}

	/**
	 * Releases the record's open hold on the earning.
	 * @return whether there was one
	 */
	public boolean releaseRecordHold(UUID marketId, UUID earningId, LedgerReference holder, String releasedBy,
			Instant now) {
		return this.jdbc.sql("""
				update ledger_earning_holds
				set released_at = :now, released_by = :releasedBy, version = version + 1, updated_at = :now
				where market_id = :marketId and earning_id = :earningId and kind = 'RECORD'
				  and reference_type = :type and reference_id = :id and released_at is null""")
			.param("now", utc(now))
			.param("releasedBy", releasedBy)
			.param("marketId", marketId)
			.param("earningId", earningId)
			.param("type", holder.type())
			.param("id", holder.id())
			.update() == 1;
	}

	/** Releases every open hold of a reversed earning: nothing is left to hold. */
	public int releaseAll(UUID marketId, UUID earningId, String releasedBy, String note, Instant now) {
		return this.jdbc.sql("""
				update ledger_earning_holds
				set released_at = :now, released_by = :releasedBy, release_note = :note, version = version + 1,
				  updated_at = :now
				where market_id = :marketId and earning_id = :earningId and released_at is null""")
			.param("now", utc(now))
			.param("releasedBy", releasedBy)
			.param("note", note)
			.param("marketId", marketId)
			.param("earningId", earningId)
			.update();
	}

	// Reversal requests

	public void insertReversal(UUID id, UUID marketId, UUID earningId, String reason, UUID requestedBy, Instant now) {
		this.jdbc.sql("""
				insert into ledger_earning_reversals (id, market_id, earning_id, status, reason, requested_by, requested_at,
				  version, created_at, updated_at)
				values (:id, :marketId, :earningId, 'PENDING_APPROVAL', :reason, :requestedBy, :now, 0, :now, :now)""")
			.param("id", id)
			.param("marketId", marketId)
			.param("earningId", earningId)
			.param("reason", reason)
			.param("requestedBy", requestedBy)
			.param("now", utc(now))
			.update();
	}

	/** The earning's latest reversal request. */
	public Optional<EarningReversalView> latestReversal(UUID marketId, UUID earningId) {
		return this.jdbc.sql(REVERSAL + "\n" + """
				 where market_id = :marketId and earning_id = :earningId order by requested_at desc, id desc limit 1""")
			.param("marketId", marketId)
			.param("earningId", earningId)
			.query((rs, rowNum) -> reversal(rs))
			.optional();
	}

	/**
	 * Records the checker's decision on a waiting request.
	 * @return whether it was decided; {@code false} if it changed first
	 */
	public boolean decideReversal(UUID marketId, UUID id, long expectedVersion, EarningReversalStatus status,
			UUID decidedBy, @Nullable String note, Instant now) {
		return this.jdbc.sql("""
				update ledger_earning_reversals
				set status = :status, decided_by = :decidedBy, decided_at = :now, note = :note, version = version + 1,
				  updated_at = :now
				where market_id = :marketId and id = :id and version = :expectedVersion
				  and status = 'PENDING_APPROVAL'""")
			.param("status", status.name())
			.param("decidedBy", decidedBy)
			.param("now", utc(now))
			.param("note", note)
			.param("marketId", marketId)
			.param("id", id)
			.param("expectedVersion", expectedVersion)
			.update() == 1;
	}

	private static EarningHoldView hold(ResultSet rs) throws SQLException {
		String type = rs.getString("reference_type");
		UUID referenceId = nullableUuid(rs, "reference_id");
		return new EarningHoldView(uuid(rs, "id"), uuid(rs, "earning_id"), EarningHoldKind.valueOf(string(rs, "kind")),
				(type != null && referenceId != null) ? LedgerReference.of(type, referenceId) : null,
				rs.getString("reason"), nullableUuid(rs, "placed_by"), instant(rs, "placed_at"));
	}

	private static EarningReversalView reversal(ResultSet rs) throws SQLException {
		return new EarningReversalView(uuid(rs, "id"), uuid(rs, "earning_id"),
				EarningReversalStatus.valueOf(string(rs, "status")), string(rs, "reason"), uuid(rs, "requested_by"),
				instant(rs, "requested_at"), nullableUuid(rs, "decided_by"),
				(rs.getObject("decided_at") != null) ? instant(rs, "decided_at") : null, rs.getString("note"),
				rs.getLong("version"));
	}

}
