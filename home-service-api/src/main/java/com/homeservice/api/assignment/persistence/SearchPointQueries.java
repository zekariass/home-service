package com.homeservice.api.assignment.persistence;

import static com.homeservice.api.assignment.persistence.TimeBlockQueries.at;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The JDBC statements on providers' obfuscated search points ({@code provider_search_points},
 * {@code provider_search_point_redraws}; assignment.yaml CANDIDATE SEARCH, Q12, Q20). Every statement
 * binds {@code :marketId}.
 * <p>
 * <b>Personal data stays in the database.</b> A home location reaches these statements only as bound
 * parameters of a draw or an annulus check, and is never stored: the point is computed by PostGIS
 * ({@code ST_Project}, on WGS 84 in metres) from the home, a distance and a bearing the caller drew.
 * No statement returns a point or a coordinate: distances come back already rounded up to the
 * caller's step, so the exact distance never leaves PostgreSQL.
 */
@Component
public class SearchPointQueries {

	private static final String HOME = "ST_SetSRID(ST_MakePoint(:homeLongitude, :homeLatitude), 4326)::geography";

	private final JdbcClient jdbc;

	SearchPointQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** A provider's point, without its coordinates. */
	public record PointState(UUID providerId, boolean reviewRequired, Instant drawnAt) {

	}

	/** A provider whose point is within the radius, with the distance rounded up to the step. */
	public record RoundedDistance(UUID providerId, int roundedMeters) {

	}

	/** The points of these providers that exist, by provider ID. */
	public Map<UUID, PointState> find(Collection<UUID> providerIds) {
		Map<UUID, PointState> found = new HashMap<>();
		List<UUID> ids = List.copyOf(providerIds);
		for (int start = 0; start < ids.size(); start += TimeBlockQueries.MAX_IDS) {
			this.jdbc.sql("""
					select provider_id, review_required, drawn_at from provider_search_points
					where market_id = :marketId and provider_id in (:providerIds)""")
				.param("marketId", MarketScope.require())
				.param("providerIds", ids.subList(start, Math.min(start + TimeBlockQueries.MAX_IDS, ids.size())))
				.query((rs, row) -> new PointState(rs.getObject(1, UUID.class), rs.getBoolean(2),
						TimeBlockQueries.instant(rs, "drawn_at")))
				.list()
				.forEach(state -> found.put(state.providerId(), state));
		}
		return found;
	}

	/** One provider's point, locked; empty if it has none, or if another transaction holds its lock. */
	public Optional<PointState> lockIfFree(UUID providerId) {
		return this.jdbc.sql("""
				select provider_id, review_required, drawn_at from provider_search_points
				where market_id = :marketId and provider_id = :providerId
				for update skip locked""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.query((rs, row) -> new PointState(rs.getObject(1, UUID.class), rs.getBoolean(2),
					TimeBlockQueries.instant(rs, "drawn_at")))
			.optional();
	}

	/**
	 * Draws a provider's first point at {@code distanceMeters} from the home in the direction
	 * {@code azimuthRadians}; a provider who already has one keeps it.
	 * @return whether a point was inserted
	 */
	public boolean insert(UUID providerId, double homeLatitude, double homeLongitude, double distanceMeters,
			double azimuthRadians, Instant now) {
		return this.jdbc.sql("""
				insert into provider_search_points (id, market_id, provider_id, point, drawn_at, review_required, version,
				    created_at, updated_at)
				values (:id, :marketId, :providerId, ST_Project(%s, :distance, :azimuth), :now, false, 0, :now, :now)
				on conflict (market_id, provider_id) do nothing""".formatted(HOME))
			.param("id", UuidV7.next())
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("homeLatitude", homeLatitude)
			.param("homeLongitude", homeLongitude)
			.param("distance", distanceMeters)
			.param("azimuth", azimuthRadians)
			.param("now", at(now))
			.update() == 1;
	}

	/** Replaces a provider's point with a new draw, and records the redraw. */
	public void redraw(UUID providerId, double homeLatitude, double homeLongitude, double distanceMeters,
			double azimuthRadians, Instant now) {
		this.jdbc.sql("""
				update provider_search_points
				   set point = ST_Project(%s, :distance, :azimuth), drawn_at = :now, version = version + 1, updated_at = :now
				 where market_id = :marketId and provider_id = :providerId""".formatted(HOME))
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("homeLatitude", homeLatitude)
			.param("homeLongitude", homeLongitude)
			.param("distance", distanceMeters)
			.param("azimuth", azimuthRadians)
			.param("now", at(now))
			.update();
		this.jdbc.sql("""
				insert into provider_search_point_redraws (id, market_id, provider_id, redrawn_at)
				values (:id, :marketId, :providerId, :now)""")
			.param("id", UuidV7.next())
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("now", at(now))
			.update();
	}

	/** Whether the home is between {@code minMeters} and {@code maxMeters} from the provider's point. */
	public boolean homeWithinAnnulus(UUID providerId, double homeLatitude, double homeLongitude, int minMeters,
			int maxMeters) {
		return this.jdbc.sql("""
				select ST_Distance(point, %s) between :min and :max from provider_search_points
				where market_id = :marketId and provider_id = :providerId""".formatted(HOME))
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("homeLatitude", homeLatitude)
			.param("homeLongitude", homeLongitude)
			.param("min", (double) minMeters)
			.param("max", (double) maxMeters)
			.query(Boolean.class)
			.optional()
			.orElse(false);
	}

	/** How many times the provider's point was redrawn at or after {@code since}. */
	public int redrawsSince(UUID providerId, Instant since) {
		return this.jdbc.sql("""
				select count(*) from provider_search_point_redraws
				where market_id = :marketId and provider_id = :providerId and redrawn_at >= :since""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("since", at(since))
			.query(Integer.class)
			.single();
	}

	public void markReviewRequired(UUID providerId, Instant now) {
		this.jdbc.sql("""
				update provider_search_points
				   set review_required = true, review_required_at = :now, version = version + 1, updated_at = :now
				 where market_id = :marketId and provider_id = :providerId and not review_required""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("now", at(now))
			.update();
	}

	/** Deletes a provider's point and its redraws (offboarding). */
	public void delete(UUID providerId) {
		for (String table : List.of("provider_search_points", "provider_search_point_redraws")) {
			this.jdbc.sql("delete from " + table + " where market_id = :marketId and provider_id = :providerId")
				.param("marketId", MarketScope.require())
				.param("providerId", providerId)
				.update();
		}
	}

	/**
	 * The providers whose point is within {@code radiusMeters} of the pin and who are not awaiting a
	 * review, each with the distance rounded up to a multiple of {@code stepMeters}; nearest first.
	 * The exact distance is computed and discarded inside the statement.
	 */
	public List<RoundedDistance> within(double pinLatitude, double pinLongitude, int radiusMeters, int stepMeters) {
		List<RoundedDistance> rows = new ArrayList<>();
		this.jdbc.sql("""
				select p.provider_id, (ceil(ST_Distance(p.point, pin.g) / :step) * :step)::integer as rounded
				from provider_search_points p,
				     (select ST_SetSRID(ST_MakePoint(:pinLongitude, :pinLatitude), 4326)::geography as g) pin
				where p.market_id = :marketId and not p.review_required and ST_DWithin(p.point, pin.g, :radius)
				order by rounded, p.provider_id""")
			.param("marketId", MarketScope.require())
			.param("pinLatitude", pinLatitude)
			.param("pinLongitude", pinLongitude)
			.param("radius", (double) radiusMeters)
			.param("step", (double) stepMeters)
			.query((rs, row) -> new RoundedDistance(rs.getObject(1, UUID.class), rs.getInt(2)))
			.list()
			.forEach(rows::add);
		return rows;
	}

	/** One provider's rounded distance from the pin, if they have a point. */
	public Optional<Integer> roundedDistance(UUID providerId, double pinLatitude, double pinLongitude, int stepMeters) {
		return this.jdbc.sql("""
				select (ceil(ST_Distance(p.point, ST_SetSRID(ST_MakePoint(:pinLongitude, :pinLatitude), 4326)::geography)
				        / :step) * :step)::integer
				from provider_search_points p where p.market_id = :marketId and p.provider_id = :providerId""")
			.param("marketId", MarketScope.require())
			.param("providerId", providerId)
			.param("pinLatitude", pinLatitude)
			.param("pinLongitude", pinLongitude)
			.param("step", (double) stepMeters)
			.query(Integer.class)
			.optional();
	}

}
