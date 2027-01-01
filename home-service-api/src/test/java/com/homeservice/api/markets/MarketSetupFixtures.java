package com.homeservice.api.markets;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.homeservice.api.shared.id.UuidV7;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Test data for market set-up. Markets created by tests stay in the shared database: the status
 * history and the audit log, which cannot be deleted, refer to them. Each test therefore creates its
 * own market with an unused code, and {@link #backToDraft} takes a market it took live back to DRAFT,
 * so the public operations and the other tests still see only Ethiopia live.
 */
public final class MarketSetupFixtures {

	/** Every permission of market set-up, as the super admin would hold them. */
	public static final String[] SUPER_ADMIN = { "markets.create-markets", "markets.view-setup",
			"markets.manage-setup", "markets.publish-settings", "markets.record-pack-evidence",
			"markets.request-go-live" };

	private final JdbcClient jdbc;

	/** The zones and cities {@link #activeZone} inserted, zone first, for {@link #removeZones}. */
	private final List<UUID[]> zones = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

	public MarketSetupFixtures(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** A two-letter code no market of the test database has. */
	public String unusedCode() {
		for (char first = 'Q'; first <= 'Z'; first++) {
			for (char second = 'A'; second <= 'Z'; second++) {
				String code = "" + first + second;
				boolean taken = this.jdbc.sql("select count(*) from markets where code = :code")
					.param("code", code)
					.query(Long.class)
					.single() > 0;
				if (!taken) {
					return code;
				}
			}
		}
		throw new IllegalStateException("No unused market code left");
	}

	/** The body of createAdminMarket, every value ILLUSTRATIVE. */
	public static Map<String, Object> marketInput(String code) {
		return Map.of("code", code, "general", general());
	}

	/** A `general` section in ETB with Amharic and English (illustrative values). */
	public static Map<String, Object> general() {
		Map<String, Object> general = new LinkedHashMap<>();
		general.put("section", "general");
		general.put("name", "Testland (example)");
		general.put("names", List.of(Map.of("language", "en", "text", "Testland", "needsReview", false),
				Map.of("language", "am", "text", "Testland", "needsReview", true)));
		general.put("defaultCurrency", "ETB");
		general.put("customerRounding", Map.of("mode", "HALF_UP", "increment", "1"));
		general.put("currencyDisplay", "CODE");
		general.put("languages", List.of("am", "en"));
		general.put("defaultLanguage", "am");
		general.put("timeZone", "Africa/Addis_Ababa");
		general.put("calendarDisplay", Map.of("calendars", List.of("ETHIOPIAN", "GREGORIAN"), "gregorianAlongside", true));
		general.put("timeOfDay", Map.of("conventions", List.of("INTERNATIONAL", "ETHIOPIAN"), "clock", "H12"));
		return general;
	}

	/** A city and an active coverage zone that is not illustrative, as set-up will draw them. */
	public UUID activeZone(UUID marketId, Instant at) {
		return activeZone(marketId, at, false);
	}

	/** Inserts an active zone (and its city) by SQL; {@code illustrative} marks sample geometry. */
	public UUID activeZone(UUID marketId, Instant at, boolean illustrative) {
		UUID city = UuidV7.next();
		UUID zone = UuidV7.next();
		Timestamp time = Timestamp.from(at);
		this.jdbc.sql("""
				insert into cities (id, market_id, name, time_zone, active, version, created_at, updated_at)
				values (:id, :market, :name, 'Africa/Addis_Ababa', true, 0, :at, :at)""")
			.param("id", city)
			.param("market", marketId)
			.param("name", "Test city " + city)
			.param("at", time)
			.update();
		this.jdbc.sql("""
				insert into coverage_zones (id, market_id, city_id, name, boundary, illustrative, active, version,
				created_at, updated_at) values (:id, :market, :city, 'Test zone',
				ST_GeomFromText('MULTIPOLYGON(((38.770 8.975, 38.830 8.975, 38.830 9.015, 38.770 9.015, 38.770 8.975)))', 4326),
				:illustrative, true, 0, :at, :at)""")
			.param("id", zone)
			.param("illustrative", illustrative)
			.param("market", marketId)
			.param("city", city)
			.param("at", time)
			.update();
		this.zones.add(new UUID[] { zone, city });
		return zone;
	}

	/**
	 * Deletes the zones and cities {@link #activeZone} inserted. Other tests count the seeded zones
	 * and cities and restore the seeded ones by deleting every other city.
	 */
	public void removeZones() {
		for (UUID[] row : this.zones) {
			this.jdbc.sql("delete from coverage_zones where id = :id").param("id", row[0]).update();
			this.jdbc.sql("delete from cities where id = :id").param("id", row[1]).update();
		}
		this.zones.clear();
	}

	/** Takes a market a test took live back to DRAFT, so only Ethiopia stays live. */
	public void backToDraft(UUID marketId) {
		this.jdbc.sql("update markets set active = false, live_since = null where id = :id and code not in ('ET', 'UG')")
			.param("id", marketId)
			.update();
		FakePackChecks.PASSING.remove(marketId);
	}

	/** The market's pack passes every check other modules will register. */
	public static void passOtherModulesChecks(UUID marketId) {
		FakePackChecks.PASSING.add(marketId);
	}

	/** The checks of other modules fail again for the market. */
	public static void failOtherModulesChecks(UUID marketId) {
		FakePackChecks.PASSING.remove(marketId);
	}

	public UUID marketId(String code) {
		return this.jdbc.sql("select id from markets where code = :code").param("code", code).query(UUID.class).single();
	}

}
