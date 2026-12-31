package com.homeservice.api.fulfilment.persistence;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Fulfilment's JDBC statements: wrong check-in attempts, attendance, staff notes and the PostGIS
 * distance. Every statement on a table binds {@code :marketId}.
 */
@Component
public class FulfilmentQueries {

	private final JdbcClient jdbc;

	FulfilmentQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	// Wrong check-in attempts (never the value tried)

	/**
	 * Step (P) of the lock order: the provider's wrong-code lock, a transaction-scoped advisory lock
	 * on the provider's ID, taken before the visit row (V) by every code or QR check-in. Two attempts
	 * of one provider, on any of their visits, then count and record one after the other, so the
	 * hourly limit across visits holds. Released when the transaction ends.
	 */
	public void lockProviderCodeAttempts(UUID providerId) {
		this.jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
			.param("key", "fulfilment.provider-code-attempts:" + providerId)
			.query((rs, n) -> 1)
			.single();
	}

	/** Records one wrong code or QR attempt. */
	public void recordWrongAttempt(UUID visitId, UUID providerId, String method, Instant at) {
		this.jdbc.sql("""
				insert into fulfilment_check_in_attempts (id, market_id, visit_id, provider_id, method, attempted_at,
				    created_at)
				values (:id, :marketId, :visitId, :providerId, :method, :at, :at)""")
			.param("id", UuidV7.next())
			.param("marketId", MarketScope.require())
			.param("visitId", visitId)
			.param("providerId", providerId)
			.param("method", method)
			.param("at", at(at))
			.update();
	}

	/** The visit's wrong attempts after {@code since} (a rolling period: one exactly as old has left it). */
	public int wrongAttemptsOnVisitSince(UUID visitId, Instant since) {
		return this.jdbc.sql("""
				select count(*) from fulfilment_check_in_attempts
				where market_id = :marketId and visit_id = :visitId and attempted_at > :since""")
			.param("marketId", MarketScope.require())
			.param("visitId", visitId)
			.param("since", at(since))
			.query(Integer.class)
			.single();
	}

	/** The times of the provider's wrong attempts after {@code since}, across all their visits, oldest first. */
	public List<Instant> wrongAttemptsByProviderSince(UUID providerId, Instant since) {
		return this.jdbc.sql("""
				select attempted_at from fulfilment_check_in_attempts
				where market_id = :marketId and provider_id = :providerId and attempted_at > :since
				order by attempted_at""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("since", at(since))
			.query((rs, n) -> rs.getObject("attempted_at", OffsetDateTime.class).toInstant())
			.list();
	}

	/**
	 * The GPS fix of the occurrence's check-in, if it has one, read by ID without loading (or locking)
	 * any row: for step (0), before the visit's lock, which then reads the check-in again.
	 */
	public Optional<UUID> checkInGpsFixOf(UUID occurrenceId) {
		return this.jdbc.sql("""
				select c.gps_fix_id from fulfilment_check_ins c
				join fulfilment_visits v on v.id = c.visit_id and v.market_id = :marketId
				where c.market_id = :marketId and v.occurrence_id = :occurrenceId and c.gps_fix_id is not null""")
			.param("marketId", MarketScope.require())
			.param("occurrenceId", occurrenceId)
			.query(UUID.class)
			.optional();
	}

	/**
	 * The GPS fix of the occurrence's PENDING no-access report, if it has one, read by ID without
	 * loading the rows (step (0) of a decision, before the visit's lock).
	 */
	public Optional<UUID> pendingNoAccessGpsFixOf(UUID occurrenceId) {
		return this.jdbc.sql("""
				select r.gps_fix_id from fulfilment_no_access_reports r
				join fulfilment_visits v on v.id = r.visit_id and v.market_id = :marketId
				where r.market_id = :marketId and v.occurrence_id = :occurrenceId and r.status = 'PENDING'
				    and r.gps_fix_id is not null""")
			.param("marketId", MarketScope.require())
			.param("occurrenceId", occurrenceId)
			.query(UUID.class)
			.optional();
	}

	// Attendance

	/** Records the assignments present at check-in. */
	public void recordPresent(UUID visitId, Set<UUID> assignmentIds, Instant at) {
		for (UUID assignmentId : assignmentIds) {
			this.jdbc.sql("""
					insert into fulfilment_attendance (id, market_id, visit_id, assignment_id, recorded_at, created_at)
					values (:id, :marketId, :visitId, :assignmentId, :at, :at)
					on conflict (visit_id, assignment_id) do nothing""")
				.param("id", UuidV7.next())
				.param("marketId", MarketScope.require())
				.param("visitId", visitId)
				.param("assignmentId", assignmentId)
				.param("at", at(at))
				.update();
		}
	}

	/** The assignments recorded as present on the visit. */
	public Set<UUID> present(UUID visitId) {
		return Set.copyOf(this.jdbc.sql("""
				select assignment_id from fulfilment_attendance where market_id = :marketId and visit_id = :visitId""")
			.param("marketId", MarketScope.require())
			.param("visitId", visitId)
			.query(UUID.class)
			.list());
	}

	// Staff notes (free text, erasable, never logged)

	/** Keeps a staff note of a step on the visit and returns its ID, which the AuditLog names. */
	public UUID addNote(UUID visitId, String action, UUID staffUserId, String note, Instant at) {
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				insert into fulfilment_visit_notes (id, market_id, visit_id, action, staff_user_id, note, created_at)
				values (:id, :marketId, :visitId, :action, :staffUserId, :note, :at)""")
			.param("id", id)
			.param("marketId", MarketScope.require())
			.param("visitId", visitId)
			.param("action", action)
			.param("staffUserId", staffUserId)
			.param("note", note)
			.param("at", at(at))
			.update();
		return id;
	}

	// Distance (no table: nothing to scope)

	/**
	 * The distance in whole metres (rounded to the nearest) between two WGS 84 points, measured on the
	 * spheroid by PostGIS ({@code geography}). The points are personal data: never logged.
	 */
	public int distanceMeters(double latitude, double longitude, double pinLatitude, double pinLongitude) {
		Optional<Double> meters = this.jdbc.sql("""
				select ST_Distance(ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326)::geography,
				    ST_SetSRID(ST_MakePoint(:pinLongitude, :pinLatitude), 4326)::geography)""")
			.param("latitude", latitude)
			.param("longitude", longitude)
			.param("pinLatitude", pinLatitude)
			.param("pinLongitude", pinLongitude)
			.query(Double.class)
			.optional();
		return (int) Math.round(meters.orElseThrow());
	}

	static OffsetDateTime at(Instant instant) {
		return instant.atOffset(ZoneOffset.UTC);
	}

}
