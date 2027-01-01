package com.homeservice.api.assignment.persistence;

import static com.homeservice.api.assignment.persistence.TimeBlockQueries.at;
import static com.homeservice.api.assignment.persistence.TimeBlockQueries.instant;
import static com.homeservice.api.assignment.persistence.TimeBlockQueries.nullableInstant;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.market.MarketScope;

/**
 * The JDBC statements on staffing records and their team slots ({@code assignment_staffing_records},
 * {@code assignment_staffing_slots}; assignment.yaml RECORDS, TEAM SLOTS). Every statement binds
 * {@code :marketId}. A record has its occurrence's ID, and its first LEAD slot that ID too.
 */
@Component
public class StaffingQueries {

	private final JdbcClient jdbc;

	StaffingQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * A stored staffing record; {@code version} is its lockVersion, {@code escalatedAt} when it was
	 * first escalated.
	 */
	public record RecordRow(UUID occurrenceId, UUID agreementId, long version, @Nullable Instant escalatedAt) {

	}

	/** A team slot; {@code removedAt} set once staff removed it. */
	public record SlotRow(UUID id, UUID occurrenceId, String role, @Nullable String skillCode, int position,
			@Nullable Instant removedAt, Instant createdAt) {

	}

	public Optional<RecordRow> find(UUID occurrenceId) {
		return this.jdbc.sql("""
				select id, agreement_id, version, escalated_at from assignment_staffing_records
				where market_id = :marketId and id = :id""")
			.param("marketId", MarketScope.require())
			.param("id", occurrenceId)
			.query(StaffingQueries::record)
			.optional();
	}

	/** Locks the record's row (lock-order step 1) and reads it as it is now. */
	public Optional<RecordRow> lock(UUID occurrenceId) {
		return this.jdbc.sql("""
				select id, agreement_id, version, escalated_at from assignment_staffing_records
				where market_id = :marketId and id = :id for update""")
			.param("marketId", MarketScope.require())
			.param("id", occurrenceId)
			.query(StaffingQueries::record)
			.optional();
	}

	/**
	 * Stores the default record of an occurrence, version 0 with its LEAD slot, unless another
	 * transaction stored it first (then this one waits for it and changes nothing).
	 * @return whether this call stored it
	 */
	public boolean insertDefault(UUID occurrenceId, UUID agreementId, Instant now) {
		UUID marketId = MarketScope.require();
		int inserted = this.jdbc.sql("""
				insert into assignment_staffing_records (id, market_id, agreement_id, version, created_at, updated_at)
				values (:id, :marketId, :agreementId, 0, :now, :now)
				on conflict do nothing""")
			.param("id", occurrenceId)
			.param("marketId", marketId)
			.param("agreementId", agreementId)
			.param("now", at(now))
			.update();
		if (inserted == 1) {
			insertSlot(occurrenceId, occurrenceId, "LEAD", null, 0, now);
		}
		return inserted == 1;
	}

	/** The next lockVersion, under the record's lock: every change of its slots or assignments. */
	public void touch(UUID occurrenceId, Instant now) {
		int updated = this.jdbc.sql("""
				update assignment_staffing_records set version = version + 1, updated_at = :now
				where market_id = :marketId and id = :id""")
			.param("marketId", MarketScope.require())
			.param("id", occurrenceId)
			.param("now", at(now))
			.update();
		if (updated != 1) {
			throw new IllegalStateException("No staffing record " + occurrenceId + " to change");
		}
	}

	/**
	 * Escalates the record, under its lock (ESCALATION AND THE QUEUE): {@code escalatedAt} is set
	 * the first time and kept after.
	 */
	public void escalate(UUID occurrenceId, Instant now) {
		int updated = this.jdbc.sql("""
				update assignment_staffing_records set escalated_at = coalesce(escalated_at, :now)
				where market_id = :marketId and id = :id""")
			.param("marketId", MarketScope.require())
			.param("id", occurrenceId)
			.param("now", at(now))
			.update();
		if (updated != 1) {
			throw new IllegalStateException("No staffing record " + occurrenceId + " to escalate");
		}
	}

	/** The record's slots that have not been removed, LEAD first, then by position. */
	public List<SlotRow> slots(UUID occurrenceId) {
		return this.jdbc.sql("""
				select id, occurrence_id, role, skill_code, position, removed_at, created_at
				from assignment_staffing_slots
				where market_id = :marketId and occurrence_id = :occurrenceId and removed_at is null
				order by position, id""")
			.param("marketId", MarketScope.require())
			.param("occurrenceId", occurrenceId)
			.query(StaffingQueries::slot)
			.list();
	}

	/** A slot, removed or not. */
	public Optional<SlotRow> slot(UUID slotId) {
		return this.jdbc.sql("""
				select id, occurrence_id, role, skill_code, position, removed_at, created_at
				from assignment_staffing_slots where market_id = :marketId and id = :id""")
			.param("marketId", MarketScope.require())
			.param("id", slotId)
			.query(StaffingQueries::slot)
			.optional();
	}

	public void insertSlot(UUID id, UUID occurrenceId, String role, @Nullable String skillCode, int position,
			Instant now) {
		this.jdbc.sql("""
				insert into assignment_staffing_slots (id, market_id, occurrence_id, role, skill_code, position,
				    created_at, updated_at)
				values (:id, :marketId, :occurrenceId, :role, :skillCode, :position, :now, :now)""")
			.param("id", id)
			.param("marketId", MarketScope.require())
			.param("occurrenceId", occurrenceId)
			.param("role", role)
			.param("skillCode", skillCode)
			.param("position", position)
			.param("now", at(now))
			.update();
	}

	public void updateSlot(UUID id, String role, @Nullable String skillCode, int position, Instant now) {
		this.jdbc.sql("""
				update assignment_staffing_slots set role = :role, skill_code = :skillCode, position = :position,
				    updated_at = :now
				where market_id = :marketId and id = :id and removed_at is null""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("role", role)
			.param("skillCode", skillCode)
			.param("position", position)
			.param("now", at(now))
			.update();
	}

	public void removeSlot(UUID id, Instant now) {
		this.jdbc.sql("""
				update assignment_staffing_slots set removed_at = :now, updated_at = :now
				where market_id = :marketId and id = :id and removed_at is null""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("now", at(now))
			.update();
	}

	private static RecordRow record(ResultSet rs, int rowNumber) throws SQLException {
		return new RecordRow(rs.getObject("id", UUID.class), rs.getObject("agreement_id", UUID.class),
				rs.getLong("version"), nullableInstant(rs, "escalated_at"));
	}

	private static SlotRow slot(ResultSet rs, int rowNumber) throws SQLException {
		return new SlotRow(rs.getObject("id", UUID.class), rs.getObject("occurrence_id", UUID.class),
				rs.getString("role"), rs.getString("skill_code"), rs.getInt("position"),
				nullableInstant(rs, "removed_at"), instant(rs, "created_at"));
	}

}
