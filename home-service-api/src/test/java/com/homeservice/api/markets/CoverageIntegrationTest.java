package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;

/**
 * Coverage zones are PostGIS polygons, and a point resolves to the zone that covers it (Plan P0.13,
 * Design §15.4), within the current market only.
 */
@IntegrationTest
class CoverageIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final UUID ADDIS_ABABA = UUID.fromString("01a2a257-e902-720c-ae6b-21560f08ddbf");

	static final UUID KAMPALA = UUID.fromString("01a2a257-e903-72f8-b839-5895b816ef90");

	static final UUID BOLE_ZONE = UUID.fromString("01a2a7ec-220b-7d81-a9ce-c1ff83b759d3");

	static final UUID KIRKOS_ZONE = UUID.fromString("01a2a7ec-220c-7a75-bcd7-7d9e226d490a");

	/** Inside the illustrative Bole rectangle (longitude 38.77 to 38.83, latitude 8.975 to 9.015). */
	static final GeoPoint IN_BOLE = new GeoPoint(8.995, 38.80);

	/** Inside the illustrative Kirkos rectangle (longitude 38.735 to 38.76, latitude 8.995 to 9.02). */
	static final GeoPoint IN_KIRKOS = new GeoPoint(9.005, 38.75);

	/** West of Addis Ababa, outside every zone. */
	static final GeoPoint OUTSIDE = new GeoPoint(9.10, 38.60);

	static final UUID TEST_ZONE = UUID.fromString("01a2a7ec-2300-7000-8000-000000000001");

	@Autowired
	CoverageService coverage;

	@Autowired
	JdbcClient jdbc;

	@AfterEach
	void restoreSeedData() {
		jdbc.sql("delete from coverage_zones where id = ?").param(TEST_ZONE).update();
		jdbc.sql("update coverage_zones set active = true where illustrative").update();
	}

	@Test
	void zonesHaveASameMarketKeyForCompositeForeignKeys() {
		String definition = jdbc
			.sql("select pg_get_constraintdef(oid) from pg_constraint"
					+ " where conrelid = 'coverage_zones'::regclass and conname = 'coverage_zones_id_market_id_key'")
			.query(String.class)
			.single();

		assertThat(definition).isEqualTo("UNIQUE (id, market_id)");
	}

	@Test
	void aPointInsideAZonePolygonResolvesToThatZone() {
		CoverageZoneView zone = MarketScope.call(ETHIOPIA, () -> coverage.findCoveringZone(IN_BOLE)).orElseThrow();

		assertThat(zone.id()).isEqualTo(BOLE_ZONE);
		assertThat(zone.cityId()).isEqualTo(ADDIS_ABABA);
		assertThat(zone.name()).isEqualTo("Bole (illustrative)");
		assertThat(zone.illustrative()).isTrue();
		assertThat(zone.names()).containsExactly(new LocalizedName("am", "ቦሌ (ለማሳያ)", true),
				new LocalizedName("en", "Bole (illustrative)", false));
		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findCoveringZone(IN_KIRKOS))).map(CoverageZoneView::id)
			.contains(KIRKOS_ZONE);
	}

	@Test
	void aPointOutsideEveryZoneResolvesToNone() {
		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findCoveringZone(OUTSIDE))).isEmpty();
		// Just east of the Bole rectangle's edge at longitude 38.83.
		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findCoveringZone(new GeoPoint(8.995, 38.835)))).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findZonesCovering(OUTSIDE))).isEmpty();
	}

	/**
	 * Zone edges are straight lines in longitude and latitude, as drawn on a map, and a point on
	 * the boundary is covered: a corner, a point on a north-south edge, and the midpoint of an
	 * east-west edge (which a geodesic edge would miss by some centimetres).
	 */
	@Test
	void aPointOnAZoneBoundaryIsCovered() {
		GeoPoint corner = new GeoPoint(8.975, 38.770);
		GeoPoint onEastEdge = new GeoPoint(8.995, 38.830);
		GeoPoint onSouthEdge = new GeoPoint(8.975, 38.800);

		for (GeoPoint point : List.of(corner, onEastEdge, onSouthEdge)) {
			assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findCoveringZone(point))).as(point.format())
				.map(CoverageZoneView::id)
				.contains(BOLE_ZONE);
		}
		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findCoveringZone(new GeoPoint(8.9749, 38.800)))).isEmpty();
	}

	/** A zone must belong to a city of its own market: the composite foreign key refuses the rest. */
	@Test
	void aZoneCannotPointAtAnotherMarketsCity() {
		assertThatThrownBy(() -> insertZone(UGANDA, ADDIS_ABABA, "Ugandan zone on Addis Ababa (test)",
				"POLYGON((38.70 8.90, 38.90 8.90, 38.90 9.10, 38.70 9.10, 38.70 8.90))"))
			.rootCause()
			.hasMessageContaining("coverage_zones_city_id_market_id_fkey");
	}

	@Test
	void anInactiveZoneCoversNothing() {
		jdbc.sql("update coverage_zones set active = false where id = ?").param(BOLE_ZONE).update();

		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findCoveringZone(IN_BOLE))).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findActiveZones())).extracting(CoverageZoneView::id)
			.doesNotContain(BOLE_ZONE)
			.contains(KIRKOS_ZONE);
	}

	/** The lookup is native SQL, which Hibernate does not scope: it must filter on the market itself. */
	@Test
	void anotherMarketsZoneNeverCoversAPoint() {
		insertZone(UGANDA, KAMPALA, "Over Addis Ababa (test)", "POLYGON((38.70 8.90, 38.90 8.90, 38.90 9.10, 38.70 9.10, 38.70 8.90))");

		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findZonesCovering(IN_BOLE))).extracting(CoverageZoneView::id)
			.containsExactly(BOLE_ZONE);
		assertThat(MarketScope.call(UGANDA, () -> coverage.findZonesCovering(IN_BOLE))).extracting(CoverageZoneView::id)
			.containsExactly(TEST_ZONE);
		assertThat(MarketScope.call(UGANDA, () -> coverage.findActiveZones())).extracting(CoverageZoneView::id)
			.containsExactly(TEST_ZONE);
	}

	@Test
	void whereZonesOverlapTheSmallestCoveringZoneWins() {
		insertZone(ETHIOPIA, ADDIS_ABABA, "All of Addis Ababa (test)",
				"POLYGON((38.50 8.80, 39.00 8.80, 39.00 9.20, 38.50 9.20, 38.50 8.80))");

		List<CoverageZoneView> zones = MarketScope.call(ETHIOPIA, () -> coverage.findZonesCovering(IN_BOLE));

		assertThat(zones).extracting(CoverageZoneView::id).containsExactly(BOLE_ZONE, TEST_ZONE);
		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findCoveringZone(IN_BOLE))).map(CoverageZoneView::id)
			.contains(BOLE_ZONE);
		assertThat(MarketScope.call(ETHIOPIA, () -> coverage.findCoveringZone(OUTSIDE))).map(CoverageZoneView::id)
			.contains(TEST_ZONE);
	}

	@Test
	void anInvalidPolygonIsRejectedByTheDatabase() {
		assertThatThrownBy(() -> insertZone(ETHIOPIA, ADDIS_ABABA, "Bow tie (test)",
				"POLYGON((38.70 8.90, 38.90 9.10, 38.90 8.90, 38.70 9.10, 38.70 8.90))"))
			.rootCause()
			.hasMessageContaining("coverage_zones_boundary_check");
	}

	@Test
	void theLookupNeedsACurrentMarket() {
		assertThatThrownBy(() -> coverage.findCoveringZone(IN_BOLE)).isInstanceOf(MarketScopeRequiredException.class);
	}

	private void insertZone(UUID market, UUID city, String name, String polygonWkt) {
		jdbc.sql("""
				insert into coverage_zones (id, market_id, city_id, name, boundary, illustrative, active, version,
				                            created_at, updated_at)
				values (?, ?, ?, ?, ST_Multi(ST_GeomFromText(?, 4326)), true, true, 0, now(), now())""")
			.param(TEST_ZONE)
			.param(market)
			.param(city)
			.param(name)
			.param(polygonWkt)
			.update();
	}

}
