package com.homeservice.api.markets.web;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusChange;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.markets.GoLiveRequestView;
import com.homeservice.api.markets.MarketSetupFixtures;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.time.TestClock;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static com.homeservice.api.markets.web.MarketSetupApi.body;
import static com.homeservice.api.markets.web.MarketSetupApi.key;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A market's cities, sub-cities and coverage zones in Admin (markets.yaml, CITIES; LOCK ORDER), over
 * HTTP and against the contract: records with a lockVersion, active or not in the status history,
 * audited with the boundary's hash, boundaries checked as the contract says and stored in right-hand
 * order, and every write a set-up write behind the market row.
 */
@IntegrationTest
class MarketGeographyIntegrationTest {

	static final Instant NOW = Instant.parse("2031-04-02T08:00:00Z");

	static final String MARKETS = "/api/v1/admin/markets";

	static final String CITIES = "/api/v1/admin/markets/{code}/cities";

	static final String CITY = "/api/v1/admin/markets/{code}/cities/{cityId}";

	static final String SUB_CITIES = "/api/v1/admin/markets/{code}/cities/{cityId}/sub-cities";

	static final String SUB_CITY = "/api/v1/admin/markets/{code}/cities/{cityId}/sub-cities/{subCityId}";

	static final String ZONES = "/api/v1/admin/markets/{code}/coverage-zones";

	static final String ZONE = "/api/v1/admin/markets/{code}/coverage-zones/{zoneId}";

	static final String PACK = "/api/v1/admin/markets/{code}/pack";

	/** The owner account of the test profile (application.yaml, home-service.identity.owner-account). */
	static final String OWNER_SUBJECT = "test-owner-account";

	/** A square drawn clockwise, longitude first: right-hand order is its reverse. */
	static final List<List<Double>> CLOCKWISE = ring(40.0, 10.0, 40.0, 10.1, 40.1, 10.1, 40.1, 10.0, 40.0, 10.0);

	static final List<List<Double>> RIGHT_HAND = ring(40.0, 10.0, 40.1, 10.0, 40.1, 10.1, 40.0, 10.1, 40.0, 10.0);

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TransactionTemplate transactions;

	@Autowired
	StatusHistory history;

	@Autowired
	AuditLog audit;

	IdentityTestData identity;

	MarketSetupApi api;

	MarketSetupFixtures fixtures;

	String superAdmin;

	final List<UUID> markets = new ArrayList<>();

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new MarketSetupApi(this.port);
		this.fixtures = new MarketSetupFixtures(this.jdbc);
		this.superAdmin = token(List.of("ET"), MarketSetupFixtures.SUPER_ADMIN);
	}

	/** Deletes every city, sub-city and zone of the test's markets, so counts of other tests hold. */
	@AfterEach
	void tearDown() {
		for (UUID marketId : this.markets) {
			this.jdbc.sql("delete from coverage_zones where market_id = :m").param("m", marketId).update();
			this.jdbc.sql("delete from sub_cities where market_id = :m").param("m", marketId).update();
			this.jdbc.sql("delete from cities where market_id = :m").param("m", marketId).update();
			this.jdbc.sql("delete from go_live_requests where market_id = :m").param("m", marketId).update();
			this.fixtures.backToDraft(marketId);
		}
		this.identity.reset();
		this.clock.useSystemTime();
	}

	// --- cities ---

	@Test
	@SuppressWarnings("unchecked")
	void aSuperAdminAddsAndChangesACityWithItsHistoryAndAudit() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		Map<String, Object> city = this.api
			.idempotent(HttpMethod.POST, cities(code), CITIES, cityInput("Example City"), this.superAdmin, 201)
			.json();
		assertThat(city).containsEntry("name", "Example City")
			.containsEntry("timeZone", "Etc/GMT-3")
			.containsEntry("active", true)
			.containsEntry("lockVersion", 0)
			.containsEntry("createdAt", NOW.toString())
			.containsEntry("names", List.of(Map.of("language", "am", "text", "Example City", "needsReview", true),
					Map.of("language", "en", "text", "Example City", "needsReview", false)));
		UUID cityId = UUID.fromString((String) city.get("id"));
		assertThat(timeline(marketId, "markets.city", cityId)).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("ACTIVE");

		// A stale lockVersion is refused; the right one deactivates the city: a transition.
		Map<String, Object> change = cityUpdate(1, "Example City", false);
		assertProblem(this.api.call(HttpMethod.PUT, cities(code) + "/" + cityId, CITY, change, this.superAdmin, 409)
			.json(), "concurrent-change");
		Map<String, Object> changed = this.api
			.call(HttpMethod.PUT, cities(code) + "/" + cityId, CITY, cityUpdate(0, "Example Town", false),
					this.superAdmin, 200)
			.json();
		assertThat(changed).containsEntry("name", "Example Town").containsEntry("active", false).containsEntry("lockVersion", 1);
		List<StatusHistoryEntry> timeline = timeline(marketId, "markets.city", cityId);
		assertThat(timeline).extracting(StatusHistoryEntry::newStatus).containsExactly("ACTIVE", "INACTIVE");
		assertThat(timeline.getLast().event()).isEqualTo("DEACTIVATE");
		// Renaming alone changes no status.
		this.api.call(HttpMethod.PUT, cities(code) + "/" + cityId, CITY, cityUpdate(1, "Example Village", false),
				this.superAdmin, 200);
		assertThat(timeline(marketId, "markets.city", cityId)).hasSize(2);
		assertThat(actions(marketId, "markets.city", cityId)).containsExactly("markets.city.created",
				"markets.city.updated", "markets.city.updated");

		List<Map<String, Object>> listed = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, cities(code), CITIES, null, this.superAdmin, 200)
			.json()
			.get("items");
		assertThat(listed).singleElement().satisfies(item -> {
			assertThat(item).containsEntry("name", "Example Village").containsEntry("active", false);
		});
		// The public list serves active cities only (and a DRAFT market not at all).
		assertThat(this.api.raw().get("/api/v1/markets/" + code + "/cities", null, null).status()).isEqualTo(404);
	}

	@Test
	@SuppressWarnings("unchecked")
	void anUnacceptableCityIsAnsweredWithEveryProblem() {
		String code = newMarket();
		this.api.idempotent(HttpMethod.POST, cities(code), CITIES, cityInput("Example City"), this.superAdmin, 201);
		Map<String, Object> input = body("name", "Example City", "names",
				List.of(text("om", "Example"), text("en", "Example"), text("en", "Again")), "timeZone", "Mars/Base",
				"active", true);
		IdentityApi.Answer answer = this.api.idempotent(HttpMethod.POST, cities(code), CITIES, input, this.superAdmin,
				422);
		assertThat((List<Map<String, Object>>) answer.json().get("errors")).containsExactlyInAnyOrder(
				Map.of("pointer", "/name", "code", "name_taken"),
				Map.of("pointer", "/names/0/language", "code", "language_not_enabled"),
				Map.of("pointer", "/names/2/language", "code", "duplicate_language"),
				Map.of("pointer", "/timeZone", "code", "unknown_time_zone"));
		// Outside the schema's limits: 400.
		this.api.idempotent(HttpMethod.POST, cities(code), CITIES, cityInput("x".repeat(101)), this.superAdmin, 400);
		this.api.idempotent(HttpMethod.PUT, cities(code) + "/" + UuidV7.next(), CITY, cityUpdate(0, "Nowhere", true),
				this.superAdmin, 404);
	}

	@Test
	void theSameIdempotencyKeyReturnsTheSameCityAndAnotherBodyIsRefused() {
		String code = newMarket();
		Map<String, String> key = key();
		String first = this.api.call(HttpMethod.POST, cities(code), CITIES, cityInput("Example City"), this.superAdmin,
				201, key, null).string("id");
		String again = this.api.call(HttpMethod.POST, cities(code), CITIES, cityInput("Example City"), this.superAdmin,
				201, key, null).string("id");
		assertThat(again).isEqualTo(first);
		assertProblem(this.api.call(HttpMethod.POST, cities(code), CITIES, cityInput("Other City"), this.superAdmin,
				422, key, null).json(), "idempotency-key-reused");
		this.api.call(HttpMethod.POST, cities(code), CITIES, cityInput("Other City"), this.superAdmin, 400, Map.of(),
				null);
	}

	/** A city seeded by a migration (here inserted by SQL) has no history until its first change. */
	@Test
	void aSeededCityStartsItsHistoryWhenItIsFirstDeactivated() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		UUID cityId = UuidV7.next();
		this.jdbc.sql("""
				insert into cities (id, market_id, name, time_zone, active, version, created_at, updated_at)
				values (:id, :m, 'Seeded City', 'Etc/GMT-3', true, 0, :at, :at)""")
			.param("id", cityId)
			.param("m", marketId)
			.param("at", Timestamp.from(NOW.minusSeconds(3600)))
			.update();
		this.api.call(HttpMethod.PUT, cities(code) + "/" + cityId, CITY, cityUpdate(0, "Seeded City", false),
				this.superAdmin, 200);
		List<StatusHistoryEntry> timeline = timeline(marketId, "markets.city", cityId);
		assertThat(timeline).extracting(StatusHistoryEntry::newStatus).containsExactly("ACTIVE", "INACTIVE");
		assertThat(timeline.getFirst().source()).isEqualTo("migration");
	}

	// --- sub-cities ---

	@Test
	@SuppressWarnings("unchecked")
	void aSuperAdminAddsAndDeactivatesASubCityOfACity() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		String cityId = city(code, "Example City");
		String path = cities(code) + "/" + cityId + "/sub-cities";
		Map<String, Object> subCity = this.api
			.idempotent(HttpMethod.POST, path, SUB_CITIES, body("name", "Example North", "names",
					List.of(text("en", "Example North")), "active", true), this.superAdmin, 201)
			.json();
		assertThat(subCity).containsEntry("cityId", cityId).containsEntry("name", "Example North").containsEntry("lockVersion", 0);
		UUID subCityId = UUID.fromString((String) subCity.get("id"));
		assertErrors(this.api
			.idempotent(HttpMethod.POST, path, SUB_CITIES, body("name", "Example North", "names", List.of(), "active",
					true), this.superAdmin, 422)
			.json(), "/name", "name_taken");
		Map<String, Object> changed = this.api
			.call(HttpMethod.PUT, path + "/" + subCityId, SUB_CITY,
					body("lockVersion", 0, "name", "Example North", "names", List.of(), "active", false),
					this.superAdmin, 200)
			.json();
		assertThat(changed).containsEntry("active", false).containsEntry("names", List.of()).containsEntry("lockVersion", 1);
		assertThat(timeline(marketId, "markets.sub-city", subCityId)).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("ACTIVE", "INACTIVE");
		assertThat(actions(marketId, "markets.sub-city", subCityId)).containsExactly("markets.sub-city.created",
				"markets.sub-city.updated");
		assertThat((List<Map<String, Object>>) this.api.call(HttpMethod.GET, path, SUB_CITIES, null, this.superAdmin, 200)
			.json()
			.get("items")).extracting(item -> item.get("id")).containsExactly(subCityId.toString());
		// A city the market does not have is 404, and so is a sub-city under another city.
		this.api.call(HttpMethod.GET, cities(code) + "/" + UuidV7.next() + "/sub-cities", SUB_CITIES, null,
				this.superAdmin, 404);
		String otherCity = city(code, "Other City");
		this.api.call(HttpMethod.PUT, cities(code) + "/" + otherCity + "/sub-cities/" + subCityId, SUB_CITY,
				body("lockVersion", 1, "name", "Example North", "names", List.of(), "active", true), this.superAdmin,
				404);
	}

	// --- coverage zones ---

	@Test
	@SuppressWarnings("unchecked")
	void aZoneDrawnInEitherOrderIsStoredInRightHandOrderAndAuditedByItsHash() throws Exception {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		String cityId = city(code, "Example City");
		Map<String, Object> zone = this.api
			.idempotent(HttpMethod.POST, zones(code), ZONES, zoneInput(cityId, "Example zone", polygon(CLOCKWISE)),
					this.superAdmin, 201)
			.json();
		Map<String, Object> boundary = (Map<String, Object>) zone.get("boundary");
		assertThat(boundary).containsEntry("type", "MultiPolygon")
			.containsEntry("coordinates", List.of(List.of(RIGHT_HAND)));
		String hash = (String) zone.get("boundaryHash");
		assertThat(hash).isEqualTo(sha256(JsonMapper.shared().writeValueAsString(boundary)));
		UUID zoneId = UUID.fromString((String) zone.get("id"));
		assertThat(this.jdbc.sql("select ST_IsPolygonCCW(boundary) from coverage_zones where id = :id")
			.param("id", zoneId)
			.query(Boolean.class)
			.single()).as("stored in right-hand order").isTrue();
		assertThat(timeline(marketId, "markets.coverage-zone", zoneId)).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("ACTIVE");
		AuditEntry created = auditEntries(marketId, "markets.coverage-zone", zoneId).getFirst();
		assertThat(created.action()).isEqualTo("markets.coverage-zone.created");
		assertThat(created.details()).contains(hash).doesNotContain("coordinates").doesNotContain("40.1");

		// Redrawn as a MultiPolygon in right-hand order: the same stored order, a new hash, both audited.
		List<List<Double>> wider = ring(40.0, 10.0, 40.2, 10.0, 40.2, 10.1, 40.0, 10.1, 40.0, 10.0);
		Map<String, Object> redrawn = this.api
			.call(HttpMethod.PUT, zones(code) + "/" + zoneId, ZONE,
					zoneUpdate(0, "Example zone", false, true, multiPolygon(List.of(wider))), this.superAdmin, 200)
			.json();
		assertThat(redrawn).containsEntry("lockVersion", 1)
			.containsEntry("boundary", Map.of("type", "MultiPolygon", "coordinates", List.of(List.of(wider))));
		String newHash = (String) redrawn.get("boundaryHash");
		assertThat(newHash).isNotEqualTo(hash);
		AuditEntry updated = auditEntries(marketId, "markets.coverage-zone", zoneId).getLast();
		assertThat(updated.action()).isEqualTo("markets.coverage-zone.updated");
		assertThat(updated.details()).contains(hash).contains(newHash);
		assertProblem(this.api
			.call(HttpMethod.PUT, zones(code) + "/" + zoneId, ZONE,
					zoneUpdate(0, "Example zone", false, false, multiPolygon(List.of(wider))), this.superAdmin, 409)
			.json(), "concurrent-change");
		this.api.call(HttpMethod.PUT, zones(code) + "/" + zoneId, ZONE,
				zoneUpdate(1, "Example zone", false, false, multiPolygon(List.of(wider))), this.superAdmin, 200);
		assertThat(timeline(marketId, "markets.coverage-zone", zoneId)).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("ACTIVE", "INACTIVE");

		// Listed with its boundary, for the market or one city; another city's ID is 404.
		List<Map<String, Object>> listed = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, zones(code) + "?cityId=" + cityId, ZONES, null, this.superAdmin, 200)
			.json()
			.get("items");
		assertThat(listed).singleElement().satisfies(item -> assertThat(item).containsEntry("active", false));
		this.api.call(HttpMethod.GET, zones(code) + "?cityId=" + UuidV7.next(), ZONES, null, this.superAdmin, 404);
	}

	/** A zone a migration seeded clockwise is returned in right-hand order too. */
	@Test
	@SuppressWarnings("unchecked")
	void aSeededClockwiseZoneIsReturnedInRightHandOrder() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		String cityId = city(code, "Example City");
		this.jdbc.sql("""
				insert into coverage_zones (id, market_id, city_id, name, boundary, illustrative, active, version,
				created_at, updated_at) values (:id, :m, :city, 'Seeded zone',
				ST_GeomFromText('MULTIPOLYGON(((40 10, 40 10.1, 40.1 10.1, 40.1 10, 40 10)))', 4326), false, true, 0, :at, :at)""")
			.param("id", UuidV7.next())
			.param("m", marketId)
			.param("city", UUID.fromString(cityId))
			.param("at", Timestamp.from(NOW))
			.update();
		List<Map<String, Object>> listed = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, zones(code), ZONES, null, this.superAdmin, 200)
			.json()
			.get("items");
		assertThat(listed).singleElement()
			.satisfies(zone -> assertThat(zone).containsEntry("boundary",
					Map.of("type", "MultiPolygon", "coordinates", List.of(List.of(RIGHT_HAND)))));
	}

	@Test
	@SuppressWarnings("unchecked")
	void boundariesAreCheckedAsTheContractSays() {
		String code = newMarket();
		String cityId = city(code, "Example City");
		List<List<Double>> bowTie = ring(40.0, 10.0, 40.1, 10.1, 40.1, 10.0, 40.0, 10.1, 40.0, 10.0);
		Map<String, Object> selfIntersecting = this.api
			.idempotent(HttpMethod.POST, zones(code), ZONES, zoneInput(cityId, "Bow tie", polygon(bowTie)),
					this.superAdmin, 422)
			.json();
		assertErrors(selfIntersecting, "/boundary", "invalid_geometry");
		assertThat((String) selfIntersecting.get("detail")).contains("Self-intersection");
		List<List<Double>> overlapping = ring(40.05, 10.05, 40.15, 10.05, 40.15, 10.15, 40.05, 10.15, 40.05, 10.05);
		assertErrors(this.api
			.idempotent(HttpMethod.POST, zones(code), ZONES,
					zoneInput(cityId, "Overlap", multiPolygon(List.of(RIGHT_HAND), List.of(overlapping))),
					this.superAdmin, 422)
			.json(), "/boundary", "invalid_geometry");
		List<List<Double>> holeOutside = ring(41.0, 11.0, 41.0, 11.01, 41.01, 11.01, 41.01, 11.0, 41.0, 11.0);
		assertErrors(this.api
			.idempotent(HttpMethod.POST, zones(code), ZONES,
					zoneInput(cityId, "Hole", polygon(RIGHT_HAND, holeOutside)), this.superAdmin, 422)
			.json(), "/boundary", "invalid_geometry");
		List<List<Double>> open = ring(40.0, 10.0, 40.1, 10.0, 40.1, 10.1, 40.0, 10.1);
		assertErrors(this.api
			.idempotent(HttpMethod.POST, zones(code), ZONES, zoneInput(cityId, "Open", polygon(open)), this.superAdmin,
					422)
			.json(), "/boundary/coordinates/0", "invalid_geometry");
		List<List<Double>> across = ring(179.5, 10.0, -179.5, 10.0, -179.5, 10.1, 179.5, 10.1, 179.5, 10.0);
		assertErrors(this.api
			.idempotent(HttpMethod.POST, zones(code), ZONES,
					zoneInput(cityId, "Across", multiPolygon(List.of(RIGHT_HAND), List.of(across))), this.superAdmin,
					422)
			.json(), "/boundary/coordinates/1/0/1", "crosses_antimeridian");
		assertErrors(this.api
			.idempotent(HttpMethod.POST, zones(code), ZONES,
					zoneInput(UuidV7.next().toString(), "Nowhere", polygon(RIGHT_HAND)), this.superAdmin, 422)
			.json(), "/cityId", "unknown_city");
		// Not GeoJSON of the contract's shape: 400.
		this.api.idempotent(HttpMethod.POST, zones(code), ZONES,
				zoneInput(cityId, "Point", body("type", "Point", "coordinates", List.of(40.0, 10.0))), this.superAdmin,
				400);
		this.api.idempotent(HttpMethod.POST, zones(code), ZONES,
				zoneInput(cityId, "Altitude", polygon(List.of(List.of(40.0, 10.0, 5.0), List.of(40.1, 10.0, 5.0),
						List.of(40.1, 10.1, 5.0), List.of(40.0, 10.0, 5.0)))),
				this.superAdmin, 400);
		assertThat((List<?>) this.api.call(HttpMethod.GET, zones(code), ZONES, null, this.superAdmin, 200)
			.json()
			.get("items")).isEmpty();
	}

	/** An active illustrative zone fails COVERAGE_ZONES; deactivated, it no longer counts at all. */
	@Test
	@SuppressWarnings("unchecked")
	void anIllustrativeZoneIsAPlaceholderThatFailsThePackWhileActive() {
		String code = newMarket();
		String cityId = city(code, "Example City");
		Map<String, Object> input = zoneInput(cityId, "Sample zone", polygon(RIGHT_HAND));
		input.put("illustrative", true);
		String zoneId = this.api.idempotent(HttpMethod.POST, zones(code), ZONES, input, this.superAdmin, 201)
			.string("id");
		assertThat(coverageItem(code).get("failures")).isEqualTo(List.of(Map.of("code", "no_active_zone"),
				Map.of("code", "zone_illustrative", "subject", zoneId)));
		this.api.call(HttpMethod.PUT, zones(code) + "/" + zoneId, ZONE,
				zoneUpdate(0, "Sample zone", true, false, polygon(RIGHT_HAND)), this.superAdmin, 200);
		assertThat(coverageItem(code).get("failures")).isEqualTo(List.of(Map.of("code", "no_active_zone")));
		this.api.idempotent(HttpMethod.POST, zones(code), ZONES, zoneInput(cityId, "Real zone", polygon(RIGHT_HAND)),
				this.superAdmin, 201);
		assertThat(coverageItem(code)).containsEntry("status", "PASSED");
	}

	// --- permissions ---

	@Test
	void writesNeedTheManagePermissionAndReadsTheViewPermission() {
		String code = newMarket();
		String cityId = city(code, "Example City");
		String viewer = token(List.of(code), "markets.view-setup");
		String manager = token(List.of(code), "markets.manage-setup");
		String nobody = token(List.of(code));
		this.api.call(HttpMethod.GET, cities(code), CITIES, null, viewer, 200);
		this.api.call(HttpMethod.GET, zones(code), ZONES, null, viewer, 200);
		this.api.call(HttpMethod.GET, cities(code) + "/" + cityId + "/sub-cities", SUB_CITIES, null, viewer, 200);
		this.api.idempotent(HttpMethod.POST, cities(code), CITIES, cityInput("Viewer City"), viewer, 403);
		this.api.idempotent(HttpMethod.POST, cities(code), CITIES, cityInput("Manager City"), manager, 403);
		this.api.call(HttpMethod.PUT, cities(code) + "/" + cityId, CITY, cityUpdate(0, "Changed", true), viewer, 403);
		this.api.idempotent(HttpMethod.POST, cities(code) + "/" + cityId + "/sub-cities", SUB_CITIES,
				body("name", "North", "names", List.of(), "active", true), viewer, 403);
		this.api.idempotent(HttpMethod.POST, zones(code), ZONES, zoneInput(cityId, "Zone", polygon(RIGHT_HAND)), viewer,
				403);
		for (String path : List.of(cities(code), zones(code), cities(code) + "/" + cityId + "/sub-cities")) {
			assertThat(this.api.raw().get(path, null, manager).status()).as(path).isEqualTo(403);
			assertThat(this.api.raw().get(path, null, nobody).status()).as(path).isEqualTo(403);
		}
		this.api.call(HttpMethod.GET, cities(code), CITIES, null, null, 401);
		this.api.call(HttpMethod.GET, MARKETS + "/AA/cities", CITIES, null, this.superAdmin, 404);
	}

	/** The owner account reads the set-up of a market only while it has a PENDING go-live request. */
	@Test
	void theOwnerAccountReadsTheGeographyOfAMarketUnderReview() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		String cityId = city(code, "Example City");
		UUID ownerId = this.identity.staffUser(OWNER_SUBJECT, List.of("ET"));
		String owner = this.identity.staffToken(ownerId, NOW);
		this.api.call(HttpMethod.GET, cities(code), CITIES, null, owner, 403);
		pendingRequest(marketId);
		this.api.call(HttpMethod.GET, cities(code), CITIES, null, owner, 200);
		this.api.call(HttpMethod.GET, zones(code), ZONES, null, owner, 200);
		this.api.call(HttpMethod.GET, cities(code) + "/" + cityId + "/sub-cities", SUB_CITIES, null, owner, 200);
		this.api.idempotent(HttpMethod.POST, cities(code), CITIES, cityInput("Owner City"), owner, 403);
	}

	// --- market isolation ---

	/**
	 * A city, sub-city or zone of market A is not usable through market B's paths: not found (or an
	 * unknown city), and A's rows are unchanged. Zones are read and written with SQL, which only the
	 * {@code market_id} condition of each statement restricts to the market.
	 */
	@Test
	void theRecordsOfOneMarketAreNotFoundThroughAnother() {
		String a = newMarket();
		String b = newMarket();
		String cityA = city(a, "City A");
		String zoneA = this.api
			.idempotent(HttpMethod.POST, zones(a), ZONES, zoneInput(cityA, "Zone A", polygon(RIGHT_HAND)),
					this.superAdmin, 201)
			.string("id");
		String subA = this.api
			.idempotent(HttpMethod.POST, cities(a) + "/" + cityA + "/sub-cities", SUB_CITIES,
					body("name", "Sub A", "names", List.of(), "active", true), this.superAdmin, 201)
			.string("id");
		Map<String, Object> before = rowsOf(cityA, subA, zoneA);

		exchange(HttpMethod.POST, cities(b) + "/" + cityA + "/sub-cities",
				body("name", "Sub B", "names", List.of(), "active", true), 404);
		assertErrors(exchange(HttpMethod.POST, zones(b), zoneInput(cityA, "Zone B", polygon(RIGHT_HAND)), 422).json(),
				"/cityId", "unknown_city");
		exchange(HttpMethod.PUT, zones(b) + "/" + zoneA, zoneUpdate(0, "Changed", false, false, polygon(CLOCKWISE)), 404);
		exchange(HttpMethod.PUT, cities(b) + "/" + cityA, cityUpdate(0, "Changed", false), 404);
		exchange(HttpMethod.PUT, cities(b) + "/" + cityA + "/sub-cities/" + subA,
				body("lockVersion", 0, "name", "Changed", "names", List.of(), "active", false), 404);
		exchange(HttpMethod.GET, zones(b) + "?cityId=" + cityA, null, 404);
		exchange(HttpMethod.GET, cities(b) + "/" + cityA + "/sub-cities", null, 404);
		assertThat(exchange(HttpMethod.GET, zones(b), null, 200).body()).doesNotContain(zoneA);
		assertThat(exchange(HttpMethod.GET, cities(b), null, 200).body()).doesNotContain(cityA);

		assertThat(rowsOf(cityA, subA, zoneA)).isEqualTo(before);
		assertThat(this.jdbc.sql("select count(*) from coverage_zones where market_id = :m")
			.param("m", this.fixtures.marketId(b))
			.query(Long.class)
			.single()).isZero();
	}

	// --- body size ---

	/** A geography write longer than 1 MiB, or of no declared length, is refused before it is read. */
	@Test
	void aWriteBodyTooLargeOrOfNoDeclaredLengthIsRefusedWith413() throws Exception {
		String code = newMarket();
		String cityId = city(code, "Example City");
		List<List<Double>> ring = new ArrayList<>();
		for (int i = 0; i < 100_000; i++) {
			ring.add(List.of(40.0 + i * 1e-6, 10.0));
		}
		ring.add(ring.getFirst());
		IdentityApi.Answer tooLarge = exchange(HttpMethod.POST, zones(code), zoneInput(cityId, "Big", polygon(ring)),
				413);
		assertThat(tooLarge.json()).containsEntry("status", 413).containsKey("correlationId");

		HttpRequest chunked = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + cities(code)))
			.header("Authorization", "Bearer " + this.superAdmin)
			.header("Content-Type", "application/json")
			.header("Idempotency-Key", UuidV7.next().toString())
			.POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(
					JsonMapper.shared().writeValueAsBytes(cityInput("Chunked City")))))
			.build();
		try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
			assertThat(client.send(chunked, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(413);
		}
		assertThat(exchange(HttpMethod.GET, cities(code), null, 200).body()).doesNotContain("Chunked City");
	}

	// --- lock order ---

	/**
	 * A city write that arrives while the go-live path holds the market row FOR UPDATE waits for it
	 * (it takes the row FOR SHARE first), and then runs under the rules of the market's new status:
	 * LIVE, where the DRAFT-only grant of the super admins (Q1 placeholder) no longer counts.
	 */
	@Test
	void aCityWriteWaitsForGoLiveAndThenRunsUnderTheLiveRules() throws Exception {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CompletableFuture<Void> goLive = CompletableFuture.runAsync(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("select id from markets where id = :id for update").param("id", marketId).query(UUID.class).single();
			locked.countDown();
			await(release);
			this.jdbc.sql("update markets set active = true, live_since = :at where id = :id")
				.param("at", Timestamp.from(NOW))
				.param("id", marketId)
				.update();
		}));
		assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
		CompletableFuture<IdentityApi.Answer> write = CompletableFuture.supplyAsync(() -> this.api.raw()
			.exchange(HttpMethod.POST, cities(code), cityInput("Late City"), null, this.superAdmin, key()));
		awaitLockWait();
		release.countDown();
		goLive.get(10, TimeUnit.SECONDS);
		IdentityApi.Answer answer = write.get(20, TimeUnit.SECONDS);
		assertThat(answer.status()).as(answer.body()).isEqualTo(403);
	}

	// --- helpers ---

	private String newMarket() {
		String code = this.fixtures.unusedCode();
		String id = this.api
			.idempotent(HttpMethod.POST, MARKETS, MARKETS, MarketSetupFixtures.marketInput(code), this.superAdmin, 201)
			.string("id");
		this.markets.add(UUID.fromString(id));
		return code;
	}

	private String city(String code, String name) {
		return this.api.idempotent(HttpMethod.POST, cities(code), CITIES, cityInput(name), this.superAdmin, 201)
			.string("id");
	}

	/** A PENDING go-live request by another staff user, as the go-live tests make one (fixture). */
	private void pendingRequest(UUID marketId) {
		UUID requestId = UuidV7.next();
		UUID requester = UuidV7.next();
		MarketScope.run(marketId, () -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("""
					insert into go_live_requests (id, market_id, status, requested_by, requested_at, pack_fingerprint,
					version, created_at, updated_at) values (:id, :m, 'PENDING', :by, :at, :fp, 0, :at, :at)""")
				.param("id", requestId)
				.param("m", marketId)
				.param("by", requester)
				.param("at", Timestamp.from(NOW))
				.param("fp", "0".repeat(64))
				.update();
			this.history.recordTransition(StatusChange.created("markets.go-live-request", requestId, marketId,
					GoLiveRequestView.Status.PENDING, "REQUEST", Actor.staff(requester.toString()), "test-fixture", null,
					NOW));
		}));
	}

	/** An exchange as the super admin with a fresh Idempotency-Key, expecting the status. */
	private IdentityApi.Answer exchange(HttpMethod method, String path, @Nullable Object body, int status) {
		IdentityApi.Answer answer = this.api.raw().exchange(method, path, body, null, this.superAdmin, key());
		assertThat(answer.status()).as(method + " " + path + " " + answer.body()).isEqualTo(status);
		return answer;
	}

	/** The stored city, sub-city and zone, as the database has them. */
	private Map<String, Object> rowsOf(String cityId, String subCityId, String zoneId) {
		return Map.of("city", row("select name, active, version, market_id from cities where id = :id", cityId),
				"subCity", row("select name, active, version, market_id from sub_cities where id = :id", subCityId),
				"zone", row("select name, active, version, market_id, ST_AsText(boundary) as boundary from coverage_zones"
						+ " where id = :id", zoneId));
	}

	private Map<String, Object> row(String sql, String id) {
		return this.jdbc.sql(sql).param("id", UUID.fromString(id)).query().singleRow();
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> coverageItem(String code) {
		List<Map<String, Object>> items = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, MARKETS + "/" + code + "/pack", PACK, null, this.superAdmin, 200)
			.json()
			.get("items");
		return items.stream().filter(item -> "COVERAGE_ZONES".equals(item.get("code"))).findFirst().orElseThrow();
	}

	private static Map<String, Object> cityInput(String name) {
		return body("name", name, "names", List.of(text("en", "Example City"), text("am", "Example City", true)),
				"timeZone", "Etc/GMT-3", "active", true);
	}

	private static Map<String, Object> cityUpdate(int lockVersion, String name, boolean active) {
		return body("lockVersion", lockVersion, "name", name, "names", List.of(text("en", name)), "timeZone",
				"Etc/GMT-3", "active", active);
	}

	private static Map<String, Object> zoneInput(String cityId, String name, Map<String, Object> boundary) {
		return body("cityId", cityId, "name", name, "names", List.of(text("en", name)), "illustrative", false,
				"active", true, "boundary", boundary);
	}

	private static Map<String, Object> zoneUpdate(int lockVersion, String name, boolean illustrative, boolean active,
			Map<String, Object> boundary) {
		return body("lockVersion", lockVersion, "name", name, "names", List.of(text("en", name)), "illustrative",
				illustrative, "active", active, "boundary", boundary);
	}

	private static Map<String, Object> text(String language, String text) {
		return text(language, text, false);
	}

	private static Map<String, Object> text(String language, String text, boolean needsReview) {
		return Map.of("language", language, "text", text, "needsReview", needsReview);
	}

	@SafeVarargs
	private static Map<String, Object> polygon(List<List<Double>>... rings) {
		return body("type", "Polygon", "coordinates", List.of(rings));
	}

	@SafeVarargs
	private static Map<String, Object> multiPolygon(List<List<List<Double>>>... polygons) {
		return body("type", "MultiPolygon", "coordinates", List.of(polygons));
	}

	private static List<List<Double>> ring(double... values) {
		List<List<Double>> ring = new ArrayList<>();
		for (int i = 0; i < values.length; i += 2) {
			ring.add(List.of(values[i], values[i + 1]));
		}
		return ring;
	}

	private List<StatusHistoryEntry> timeline(UUID marketId, String recordType, UUID recordId) {
		return MarketScope.call(marketId, () -> this.history.timeline(marketId, recordType, recordId));
	}

	private List<AuditEntry> auditEntries(UUID marketId, String targetType, UUID targetId) {
		return MarketScope.call(marketId, () -> this.audit.entriesFor(marketId, targetType, targetId.toString()));
	}

	private List<String> actions(UUID marketId, String targetType, UUID targetId) {
		return auditEntries(marketId, targetType, targetId).stream().map(AuditEntry::action).toList();
	}

	private String token(List<String> markets, String... permissions) {
		return this.identity.staffToken(this.identity.staffUser("test-geography-" + UuidV7.next(), markets, permissions),
				NOW);
	}

	/** Polls PostgreSQL until a backend waits for a row lock on the markets table (deterministic). */
	private void awaitLockWait() throws InterruptedException {
		for (int i = 0; i < 200; i++) {
			long waiting = this.jdbc.sql("""
					select count(*) from pg_stat_activity
					where datname = current_database() and wait_event_type = 'Lock' and query ilike '%markets%'""")
				.query(Long.class)
				.single();
			if (waiting > 0) {
				return;
			}
			Thread.sleep(50);
		}
		throw new AssertionError("No request waited for the market row");
	}

	private static void await(CountDownLatch latch) {
		try {
			if (!latch.await(20, TimeUnit.SECONDS)) {
				throw new AssertionError("Not released");
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}

	private static String sha256(String value) throws Exception {
		return HexFormat.of()
			.formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
	}

	private static String cities(String code) {
		return MARKETS + "/" + code + "/cities";
	}

	private static String zones(String code) {
		return MARKETS + "/" + code + "/coverage-zones";
	}

	private static void assertProblem(Map<String, Object> problem, String type) {
		assertThat(problem).containsEntry("type", "urn:home-service:problem:" + type);
	}

	@SuppressWarnings("unchecked")
	private static void assertErrors(Map<String, Object> problem, String pointer, String code) {
		assertThat((List<Map<String, Object>>) problem.get("errors")).contains(Map.of("pointer", pointer, "code", code));
	}

}
