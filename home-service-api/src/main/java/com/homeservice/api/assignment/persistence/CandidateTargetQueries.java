package com.homeservice.api.assignment.persistence;

import static com.homeservice.api.assignment.persistence.TimeBlockQueries.at;
import static com.homeservice.api.assignment.persistence.TimeBlockQueries.instant;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * The JDBC statements on {@code candidate_request_targets}: what booking recorded for the candidate
 * search of one of its requests. Every statement binds {@code :marketId}. The map pin is personal
 * data: it is written and compared here and read only as a PostGIS geography inside the search
 * query, never returned by {@link TargetRow} except as the coordinates the comparison needs.
 */
@Component
public class CandidateTargetQueries {

	private static final String COLUMNS = """
			id, request_id, service_code, variant_code, risk_tier_code, pin_latitude, pin_longitude, coverage_zone_id,
			language_codes, customer_id, search_count, recorded_at, version""";

	private final JdbcClient jdbc;

	CandidateTargetQueries(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * A recorded target. {@link #toString} leaves out the pin.
	 */
	public record TargetRow(UUID id, UUID requestId, String serviceCode, @Nullable String variantCode,
			String riskTierCode, @Nullable Double pinLatitude, @Nullable Double pinLongitude, @Nullable UUID coverageZoneId,
			List<String> languageCodes, @Nullable UUID customerId, int searchCount, Instant recordedAt, long version) {

		public boolean hasPin() {
			return this.pinLatitude != null && this.pinLongitude != null;
		}

		@Override
		public String toString() {
			return "TargetRow[id=" + this.id + ", requestId=" + this.requestId + ", serviceCode=" + this.serviceCode
					+ ", pin=<redacted>, coverageZoneId=" + this.coverageZoneId + ", searchCount=" + this.searchCount
					+ "]";
		}

	}

	/** The values booking records. {@link #toString} leaves out the pin. */
	public record TargetValues(String serviceCode, @Nullable String variantCode, String riskTierCode,
			@Nullable Double pinLatitude, @Nullable Double pinLongitude, @Nullable UUID coverageZoneId,
			List<String> languageCodes, @Nullable UUID customerId, String recordedByType, String recordedById) {

		@Override
		public String toString() {
			return "TargetValues[serviceCode=" + this.serviceCode + ", pin=<redacted>, coverageZoneId="
					+ this.coverageZoneId + "]";
		}

	}

	/** The target of a request, locked for the rest of the transaction. */
	/** The request's target, read without a lock (a search only reads it). */
	public Optional<TargetRow> find(UUID requestId) {
		return this.jdbc.sql("select " + COLUMNS
				+ " from candidate_request_targets where market_id = :marketId and request_id = :requestId")
			.param("marketId", MarketScope.require())
			.param("requestId", requestId)
			.query(CandidateTargetQueries::row)
			.optional();
	}

	public Optional<TargetRow> findForUpdate(UUID requestId) {
		return this.jdbc.sql("select " + COLUMNS
				+ " from candidate_request_targets where market_id = :marketId and request_id = :requestId for update")
			.param("marketId", MarketScope.require())
			.param("requestId", requestId)
			.query(CandidateTargetQueries::row)
			.optional();
	}

	public Optional<TargetRow> findById(UUID id) {
		return this.jdbc.sql("select " + COLUMNS
				+ " from candidate_request_targets where market_id = :marketId and id = :id for update")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.query(CandidateTargetQueries::row)
			.optional();
	}

	public TargetRow insert(UUID requestId, TargetValues values, Instant now) {
		UUID id = UuidV7.next();
		this.jdbc.sql("""
				insert into candidate_request_targets (id, market_id, request_id, service_code, variant_code, risk_tier_code,
				    pin_latitude, pin_longitude, coverage_zone_id, language_codes, customer_id, search_count, recorded_at,
				    recorded_by_type, recorded_by_id, version, created_at, updated_at)
				values (:id, :marketId, :requestId, :serviceCode, :variantCode, :riskTierCode, :latitude, :longitude,
				    :zoneId, cast(:languages as varchar(8)[]), :customerId, 0, :now, :byType, :byId, 0, :now, :now)""")
			.param("id", id)
			.param("marketId", MarketScope.require())
			.param("requestId", requestId)
			.params(values(values))
			.param("now", at(now))
			.update();
		return findById(id).orElseThrow();
	}

	public void update(UUID id, TargetValues values, Instant now) {
		this.jdbc.sql("""
				update candidate_request_targets
				   set service_code = :serviceCode, variant_code = :variantCode, risk_tier_code = :riskTierCode,
				       pin_latitude = :latitude, pin_longitude = :longitude, coverage_zone_id = :zoneId,
				       language_codes = cast(:languages as varchar(8)[]), customer_id = :customerId, recorded_at = :now,
				       recorded_by_type = :byType, recorded_by_id = :byId, version = version + 1, updated_at = :now
				 where market_id = :marketId and id = :id""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.params(values(values))
			.param("now", at(now))
			.update();
	}

	/** Counts one more candidate search of the target. */
	public void countSearch(UUID id, Instant now) {
		this.jdbc.sql("""
				update candidate_request_targets set search_count = search_count + 1, version = version + 1, updated_at = :now
				 where market_id = :marketId and id = :id""")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.param("now", at(now))
			.update();
	}

	public boolean delete(UUID id) {
		return this.jdbc.sql("delete from candidate_request_targets where market_id = :marketId and id = :id")
			.param("marketId", MarketScope.require())
			.param("id", id)
			.update() == 1;
	}

	private static Map<String, Object> values(TargetValues values) {
		Map<String, Object> parameters = new HashMap<>();
		parameters.put("serviceCode", values.serviceCode());
		parameters.put("variantCode", values.variantCode());
		parameters.put("riskTierCode", values.riskTierCode());
		parameters.put("latitude", values.pinLatitude());
		parameters.put("longitude", values.pinLongitude());
		parameters.put("zoneId", values.coverageZoneId());
		parameters.put("languages", "{" + String.join(",", values.languageCodes()) + "}");
		parameters.put("customerId", values.customerId());
		parameters.put("byType", values.recordedByType());
		parameters.put("byId", values.recordedById());
		return parameters;
	}

	private static TargetRow row(ResultSet rs, int rowNumber) throws SQLException {
		Array languages = rs.getArray("language_codes");
		return new TargetRow(rs.getObject("id", UUID.class), rs.getObject("request_id", UUID.class),
				rs.getString("service_code"), rs.getString("variant_code"), rs.getString("risk_tier_code"),
				(Double) rs.getObject("pin_latitude"), (Double) rs.getObject("pin_longitude"),
				rs.getObject("coverage_zone_id", UUID.class),
				(languages == null) ? List.of() : Arrays.stream((Object[]) languages.getArray()).map(String::valueOf).toList(),
				rs.getObject("customer_id", UUID.class), rs.getInt("search_count"), instant(rs, "recorded_at"),
				rs.getLong("version"));
	}

}
