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
