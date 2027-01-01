package com.homeservice.api.markets.web;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.time.TestClock;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.administration.versioning.ConfigVersions;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.markets.MarketSetupFixtures;
import com.homeservice.api.shared.market.MarketScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;

import static com.homeservice.api.markets.web.MarketSetupApi.body;
import static com.homeservice.api.markets.web.MarketSetupApi.key;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Market set-up in Admin, first slice (markets.yaml): the reference data, the markets of this cell
 * in every status, and creating a DRAFT market with its `general` section, over HTTP and against
 * the contract.
 */
@IntegrationTest
class MarketSetupIntegrationTest {

	static final Instant NOW = Instant.parse("2031-03-02T08:00:00Z");

	static final String MARKETS = "/api/v1/admin/markets";

	static final String MARKET = "/api/v1/admin/markets/{code}";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	ConfigVersions versions;

	@Autowired
	@Qualifier("marketsGeneralConfigType")
	ConfigType general;

	@Autowired
	StatusHistory history;

	@Autowired
	AuditLog audit;

	IdentityTestData identity;

	MarketSetupApi api;

	MarketSetupFixtures fixtures;

	String superAdmin;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.api = new MarketSetupApi(this.port);
		this.fixtures = new MarketSetupFixtures(this.jdbc);
		this.superAdmin = token(List.of("ET"), MarketSetupFixtures.SUPER_ADMIN);
	}

	@AfterEach
	void tearDown() {
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	@SuppressWarnings("unchecked")
	void staffReadThePlatformCurrenciesAndLanguages() {
		String anyStaff = token(List.of("ET"));
		List<Map<String, Object>> currencies = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, "/api/v1/admin/reference/currencies", "/api/v1/admin/reference/currencies", null,
					anyStaff, 200)
			.json()
			.get("items");
		assertThat(currencies).contains(Map.of("code", "ETB", "exponent", 2, "name", "Ethiopian Birr"),
				Map.of("code", "UGX", "exponent", 0, "name", "Ugandan Shilling"),
				Map.of("code", "KWD", "exponent", 3, "name", "Kuwaiti Dinar"));
		assertThat(currencies).extracting(currency -> currency.get("code")).isSorted().doesNotContain("XAU", "BOV");
		List<Map<String, Object>> languages = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, "/api/v1/admin/reference/languages", "/api/v1/admin/reference/languages", null,
					anyStaff, 200)
			.json()
			.get("items");
		assertThat(languages).contains(Map.of("code", "am", "name", "Amharic", "script", "Ethi"));
		this.api.call(HttpMethod.GET, "/api/v1/admin/reference/currencies", "/api/v1/admin/reference/currencies", null,
				null, 401);
	}

	@Test
	void theSeededMarketsAreEthiopiaLiveAndUgandaDraftWithTheirStatusHistory() {
		Map<String, Object> ethiopia = this.api.call(HttpMethod.GET, MARKETS + "/ET", MARKET, null, this.superAdmin, 200)
			.json();
		assertThat(ethiopia).containsEntry("status", "LIVE")
			.containsEntry("defaultCurrency", "ETB")
			.containsEntry("languages", List.of("am", "en"))
			.containsEntry("defaultLanguage", "am")
			.containsEntry("liveSince", "2026-12-23T10:00:00Z")
			.doesNotContainKey("createdBy");
		Map<String, Object> uganda = this.api.call(HttpMethod.GET, MARKETS + "/UG", MARKET, null, this.superAdmin, 200)
			.json();
		assertThat(uganda).containsEntry("status", "DRAFT").containsEntry("defaultLanguage", "en").doesNotContainKey("liveSince");
		UUID ug = this.fixtures.marketId("UG");
		List<StatusHistoryEntry> timeline = MarketScope.call(ug, () -> this.history.timeline(ug, "markets.market", ug));
		assertThat(timeline).first().satisfies(entry -> {
			assertThat(entry.previousStatus()).isNull();
			assertThat(entry.newStatus()).isEqualTo("DRAFT");
		});
	}

	@Test
	@SuppressWarnings("unchecked")
	void aSuperAdminCreatesADraftMarketWithVersionOneOfItsGeneralSection() {
		String code = this.fixtures.unusedCode();
		Map<String, Object> created = this.api
			.idempotent(HttpMethod.POST, MARKETS, MARKETS, MarketSetupFixtures.marketInput(code), this.superAdmin, 201)
			.json();
		assertThat(created).containsEntry("code", code)
			.containsEntry("status", "DRAFT")
			.containsEntry("name", "Testland (example)")
			.containsEntry("defaultCurrency", "ETB")
			.containsEntry("languages", List.of("am", "en"))
			.containsEntry("timeZone", "Africa/Addis_Ababa")
			.containsEntry("createdAt", NOW.toString())
			.containsKey("createdBy")
			.doesNotContainKey("liveSince");
		assertThat((Map<String, Object>) created.get("pack")).containsEntry("complete", false);
		UUID marketId = UUID.fromString((String) created.get("id"));

		List<ConfigVersion> general = MarketScope.call(marketId, () -> this.versions.history(this.general, "default"));
		assertThat(general).singleElement().satisfies(version -> {
			assertThat(version.number()).isEqualTo(1);
			assertThat(version.status()).hasToString("PUBLISHED");
			assertThat(version.effectiveFrom()).isEqualTo(NOW);
			assertThat(version.content().tree().get("customerRounding").get("increment").asString()).isEqualTo("1");
		});
		List<StatusHistoryEntry> timeline = MarketScope.call(marketId,
				() -> this.history.timeline(marketId, "markets.market", marketId));
		assertThat(timeline).singleElement().satisfies(entry -> assertThat(entry.newStatus()).isEqualTo("DRAFT"));
		List<AuditEntry> audited = MarketScope.call(marketId,
				() -> this.audit.entriesFor(marketId, "markets.market", marketId.toString()));
		assertThat(audited).extracting(AuditEntry::action).containsExactly("markets.market.created");

		// A DRAFT market is not served by the public operations.
		assertThat(this.api.raw().get("/api/v1/markets/" + code, null, null).status()).isEqualTo(404);
		List<Map<String, Object>> drafts = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, MARKETS + "?status=DRAFT", MARKETS, null, this.superAdmin, 200)
			.json()
			.get("items");
		assertThat(drafts).extracting(market -> market.get("code")).contains(code, "UG").doesNotContain("ET");
	}

	@Test
	void theSameIdempotencyKeyReturnsTheSameMarketAndAnotherBodyIsRefused() {
		String code = this.fixtures.unusedCode();
		Map<String, String> key = key();
		IdentityApi.Answer first = this.api.call(HttpMethod.POST, MARKETS, MARKETS, MarketSetupFixtures.marketInput(code),
				this.superAdmin, 201, key, null);
		IdentityApi.Answer again = this.api.call(HttpMethod.POST, MARKETS, MARKETS, MarketSetupFixtures.marketInput(code),
				this.superAdmin, 201, key, null);
		assertThat(again.string("id")).isEqualTo(first.string("id"));
		IdentityApi.Answer reused = this.api.call(HttpMethod.POST, MARKETS, MARKETS,
				MarketSetupFixtures.marketInput(this.fixtures.unusedCode()), this.superAdmin, 422, key, null);
		assertThat(reused.string("type")).isEqualTo("urn:home-service:problem:idempotency-key-reused");
		this.api.call(HttpMethod.POST, MARKETS, MARKETS, MarketSetupFixtures.marketInput(this.fixtures.unusedCode()),
				this.superAdmin, 400, Map.of(), null);
	}

	@Test
	@SuppressWarnings("unchecked")
	void anUnacceptableMarketIsAnsweredWithEveryProblem() {
		Map<String, Object> general = MarketSetupFixtures.general();
		general.put("defaultCurrency", "UGX");
		general.put("customerRounding", Map.of("mode", "HALF_UP", "increment", "0.5"));
		general.put("defaultLanguage", "om");
		general.put("timeZone", "Mars/Olympus_Mons");
		general.put("languages", List.of("am", "en", "xx"));
		IdentityApi.Answer answer = this.api.idempotent(HttpMethod.POST, MARKETS, MARKETS,
				body("code", "ET", "general", general), this.superAdmin, 422);
		assertThat((List<Map<String, Object>>) answer.json().get("errors")).containsExactlyInAnyOrder(
				Map.of("pointer", "/code", "code", "code_taken"),
				Map.of("pointer", "/general/customerRounding/increment", "code", "rounding_not_aligned"),
				Map.of("pointer", "/general/languages/2", "code", "unknown_language"),
				Map.of("pointer", "/general/defaultLanguage", "code", "default_language_not_enabled"),
				Map.of("pointer", "/general/timeZone", "code", "unknown_time_zone"));
		Map<String, Object> unknownCurrency = MarketSetupFixtures.general();
		unknownCurrency.put("defaultCurrency", "XAU");
		IdentityApi.Answer currency = this.api.idempotent(HttpMethod.POST, MARKETS, MARKETS,
				body("code", this.fixtures.unusedCode(), "general", unknownCurrency), this.superAdmin, 422);
		assertThat((List<Map<String, Object>>) currency.json().get("errors"))
			.containsExactly(Map.of("pointer", "/general/defaultCurrency", "code", "unknown_currency"));
	}

	@Test
	@SuppressWarnings("unchecked")
	void aNullInsideTheSettingsListsOrAnOverlongIncrementIsUnacceptableNotAnError() {
		Map<String, Object> general = MarketSetupFixtures.general();
		general.put("languages", java.util.Arrays.asList("am", null, "en"));
		general.put("names", java.util.Arrays.asList((Object) null));
		general.put("calendarDisplay", Map.of("calendars", java.util.Arrays.asList("GREGORIAN", null),
				"gregorianAlongside", false));
		general.put("timeOfDay", Map.of("conventions", java.util.Arrays.asList((Object) null), "clock", "H24"));
		IdentityApi.Answer answer = this.api.idempotent(HttpMethod.POST, MARKETS, MARKETS,
				body("code", this.fixtures.unusedCode(), "general", general), this.superAdmin, 422);
		assertThat((List<Map<String, Object>>) answer.json().get("errors")).containsExactlyInAnyOrder(
				Map.of("pointer", "/general/names/0", "code", "invalid"),
				Map.of("pointer", "/general/languages/1", "code", "invalid"),
				Map.of("pointer", "/general/calendarDisplay/calendars/1", "code", "invalid"),
				Map.of("pointer", "/general/timeOfDay/conventions/0", "code", "invalid"));
		Map<String, Object> overlong = MarketSetupFixtures.general();
		overlong.put("customerRounding", Map.of("mode", "HALF_UP", "increment", "1".repeat(19)));
		IdentityApi.Answer increment = this.api.idempotent(HttpMethod.POST, MARKETS, MARKETS,
				body("code", this.fixtures.unusedCode(), "general", overlong), this.superAdmin, 422);
		assertThat((List<Map<String, Object>>) increment.json().get("errors"))
			.containsExactly(Map.of("pointer", "/general/customerRounding/increment", "code", "invalid"));
	}

	@Test
	void creatingAMarketNeedsTheCreatePermission() {
		String viewer = token(List.of("ET"), "markets.view-setup", "markets.manage-setup");
		this.api.idempotent(HttpMethod.POST, MARKETS, MARKETS, MarketSetupFixtures.marketInput(this.fixtures.unusedCode()),
				viewer, 403);
	}

	@Test
	@SuppressWarnings("unchecked")
	void staffSeeTheMarketsInWhichTheyHoldViewSetup() {
		String code = this.fixtures.unusedCode();
		this.api.idempotent(HttpMethod.POST, MARKETS, MARKETS, MarketSetupFixtures.marketInput(code), this.superAdmin, 201);
		String ethiopiaOnly = token(List.of("ET"), "markets.view-setup");
		List<Map<String, Object>> seen = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, MARKETS, MARKETS, null, ethiopiaOnly, 200)
			.json()
			.get("items");
		assertThat(seen).extracting(market -> market.get("code")).containsExactly("ET");
		this.api.call(HttpMethod.GET, MARKETS + "/" + code, MARKET, null, ethiopiaOnly, 403);
		this.api.call(HttpMethod.GET, MARKETS + "/UG", MARKET, null, ethiopiaOnly, 403);
		List<Map<String, Object>> all = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, MARKETS, MARKETS, null, this.superAdmin, 200)
			.json()
			.get("items");
		assertThat(all).extracting(market -> market.get("code")).contains("ET", "UG", code).isSorted();
		String nobody = token(List.of("ET"));
		assertThat((List<?>) this.api.call(HttpMethod.GET, MARKETS, MARKETS, null, nobody, 200).json().get("items"))
			.isEmpty();
	}

	@Test
	void theMarketIsNamedByThePathAndAnotherXMarketIsRefused() {
		this.api.call(HttpMethod.GET, MARKETS + "/AA", MARKET, null, this.superAdmin, 404);
		this.api.call(HttpMethod.GET, MARKETS + "/UG", MARKET, null, this.superAdmin, 400, Map.of(), "ET");
		this.api.call(HttpMethod.GET, MARKETS + "/ET", MARKET, null, this.superAdmin, 200, Map.of(), "ET");
	}

	private String token(List<String> markets, String... permissions) {
		return this.identity.staffToken(
				this.identity.staffUser("test-setup-" + com.homeservice.api.shared.id.UuidV7.next(), markets, permissions),
				NOW);
	}

}
