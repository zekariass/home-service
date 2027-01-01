package com.homeservice.api.markets.web;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.StatusHistory;
import com.homeservice.api.administration.StatusHistoryEntry;
import com.homeservice.api.administration.versioning.ConfigVersionLifecycle;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.markets.MarketSetupFixtures;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.time.TestClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import static com.homeservice.api.markets.web.MarketSetupApi.body;
import static com.homeservice.api.markets.web.MarketSetupApi.key;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Settings section versions of a market (markets.yaml, SETTINGS SECTIONS AND VERSIONS), over HTTP
 * and against the contract: the sections, drafts and their validation, publishing now or later,
 * cancelling, discarding, and the approval a LIVE market's money and legal-identity sections need
 * (decision register, Market set-up Q4). The markets, their versions, status history and audit
 * entries stay in the shared database (they cannot be deleted); each test uses its own market, and
 * a market a test took LIVE goes back to DRAFT afterwards.
 */
@IntegrationTest
class MarketSettingsIntegrationTest {

	static final Instant NOW = Instant.parse("2031-03-02T08:00:00Z");

	static final String MARKETS = "/api/v1/admin/markets";

	static final String SETTINGS = "/api/v1/admin/markets/{code}/settings";

	static final String VERSIONS = SETTINGS + "/{section}/versions";

	static final String VERSION = VERSIONS + "/{versionId}";

	static final String PACK = "/api/v1/admin/markets/{code}/pack";

	static final String[] MAKER = { "markets.view-setup", "markets.manage-setup", "markets.publish-settings",
			"markets.approve-settings" };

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

	final List<UUID> created = new ArrayList<>();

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
		this.created.forEach(this.fixtures::backToDraft);
		this.created.clear();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	// --- sections ---

	@Test
	@SuppressWarnings("unchecked")
	void theSettingsListEverySectionInOrderWithWhatItNeeds() {
		String code = newMarket();
		Map<String, Object> settings = this.api
			.call(HttpMethod.GET, settings(code), SETTINGS, null, this.superAdmin, 200)
			.json();
		assertThat(settings).containsEntry("marketCode", code).containsEntry("marketStatus", "DRAFT");
		List<Map<String, Object>> sections = (List<Map<String, Object>>) settings.get("sections");
		assertThat(sections).extracting(section -> section.get("section"))
			.containsExactly("general", "phone", "address", "id-types", "calendar", "tax", "invoice-numbering",
					"legal-terms", "legal-privacy-notice", "legal-provider-agreement", "payments", "payouts", "messaging");
		assertThat(sections).allSatisfy(section -> assertThat(section).containsEntry("ownerModule", "markets")
			.containsEntry("approvalRequired", false));
		Map<String, Map<String, Object>> byCode = bySection(sections);
		assertThat(byCode.get("phone")).containsEntry("requiredForGoLive", false).doesNotContainKey("inEffect");
		assertThat(byCode.get("address")).containsEntry("requiredForGoLive", true);
		assertThat((Map<String, Object>) byCode.get("general").get("inEffect")).containsEntry("version", 1)
			.containsEntry("status", "PUBLISHED")
			.containsEntry("inEffect", true);
		this.api.call(HttpMethod.GET, settings(code), SETTINGS, null, token(List.of("ET")), 403);
	}

	// --- drafts and publishing ---

	@Test
	@SuppressWarnings("unchecked")
	void aDraftIsCreatedEditedAndPublishedWithItsHistoryAndAudit() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		Map<String, String> createKey = key();
		Map<String, Object> draft = this.api
			.call(HttpMethod.POST, versions(code, "phone"), VERSIONS, draftInput(phone("ET")), this.superAdmin, 201,
					createKey, null)
			.json();
		assertThat(draft).containsEntry("status", "DRAFT").containsEntry("lockVersion", 0).containsEntry("version", 1)
			.containsEntry("section", "phone").containsEntry("inEffect", false)
			.containsEntry("content", phone("ET"));
		String id = (String) draft.get("versionId");
		// The same Idempotency-Key answers with the same version.
		assertThat(this.api
			.call(HttpMethod.POST, versions(code, "phone"), VERSIONS, draftInput(phone("ET")), this.superAdmin, 201,
					createKey, null)
			.string("versionId")).isEqualTo(id);
		// One open version per section.
		assertProblem(this.api.idempotent(HttpMethod.POST, versions(code, "phone"), VERSIONS, draftInput(phone("ET")),
				this.superAdmin, 409).json(), "config-version-conflict");

		assertProblem(this.api.call(HttpMethod.PUT, version(code, "phone", id), VERSION,
				body("lockVersion", 1, "content", phone("ET", "KE")), this.superAdmin, 409).json(), "concurrent-change");
		Map<String, Object> edited = this.api
			.call(HttpMethod.PUT, version(code, "phone", id), VERSION,
					body("lockVersion", 0, "changeSummary", "Add a region (example)", "content", phone("ET", "KE")),
					this.superAdmin, 200)
			.json();
		assertThat(edited).containsEntry("lockVersion", 1).containsEntry("content", phone("ET", "KE"));

		assertProblem(publish(code, "phone", id, 0, null, this.superAdmin, 409).json(), "concurrent-change");
		Map<String, Object> published = publish(code, "phone", id, 1, null, this.superAdmin, 200).json();
		assertThat(published).containsEntry("status", "PUBLISHED").containsEntry("inEffect", true)
			.containsEntry("effectiveFrom", NOW.toString()).containsEntry("lockVersion", 2);
		assertProblem(this.api.call(HttpMethod.PUT, version(code, "phone", id), VERSION,
				body("lockVersion", 2, "content", phone("ET")), this.superAdmin, 409).json(),
				"config-version-state-conflict");

		List<Map<String, Object>> list = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, versions(code, "phone"), VERSIONS, null, this.superAdmin, 200)
			.json()
			.get("items");
		assertThat(list).extracting(item -> item.get("versionId")).containsExactly(id);
		assertThat(actions(marketId, id)).containsExactly("config.version.created", "config.version.published");
		assertThat(timeline(marketId, id)).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("DRAFT", "PUBLISHED");
	}

	@Test
	void theContentIsValidatedForItsSection() {
		String code = newMarket();
		assertErrors(create(code, "phone", phone("XX"), 422), "/content/numberingRegions/0", "unknown_numbering_region");
		assertErrors(create(code, "phone", phone("ET", "ET"), 422), "/content/numberingRegions/1", "invalid");
		assertErrors(create(code, "address", phone("ET"), 422), "/content/section", "section_mismatch");

		Map<String, Object> noLength = addressField("street", "TEXT", null);
		assertErrors(create(code, "address", address(noLength), 422), "/content/fields/0/maxLength", "invalid");
		Map<String, Object> street = addressField("street", "TEXT", 120);
		assertErrors(create(code, "address", address(street, street), 422), "/content/fields/1/key", "duplicate_code");
		assertErrors(create(code, "address", address(addressField("city", "CITY", 40)), 422),
				"/content/fields/0/maxLength", "invalid");

		assertErrors(create(code, "id-types", idTypes("national-id", texts("am", "en")), 422), "/content/types/0/code",
				"invalid");
		assertErrors(create(code, "id-types", idTypes("NATIONAL_ID", texts("fr")), 422),
				"/content/types/0/names/0/language", "language_not_enabled");

		assertErrors(create(code, "calendar", calendar(List.of(holiday("GREGORIAN_FIXED", 2, 30)), List.of()), 422),
				"/content/holidays/0/dateRule", "invalid_rule");
		assertErrors(create(code, "calendar", calendar(List.of(holiday("ETHIOPIAN_FIXED", 13, 7)), List.of()), 422),
				"/content/holidays/0/dateRule", "invalid_rule");
		assertErrors(create(code, "calendar", calendar(List.of(),
				List.of(hours(1, "08:00", "12:00"), hours(1, "11:00", "17:00"))), 422), "/content/businessHours/1",
				"overlapping_hours");
		assertErrors(create(code, "calendar", calendar(List.of(), List.of(hours(8, "08:00", "12:00"))), 422),
				"/content/businessHours/0/dayOfWeek", "invalid");

		assertErrors(create(code, "legal-terms", legal("legal-terms", "fr"), 422), "/content/texts/0/language",
				"language_not_enabled");

		// The market's record fixes these until it follows the general version in effect (fail closed).
		Map<String, Object> renamed = MarketSetupFixtures.general();
		renamed.put("name", "Another name (example)");
		renamed.put("defaultCurrency", "UGX");
		Map<String, Object> problem = create(code, "general", renamed, 422);
		assertErrors(problem, "/content/name", "not_supported");
		assertErrors(problem, "/content/defaultCurrency", "not_supported");

		// Valid content of each validated section is accepted.
		create(code, "address", address(addressField("location", "LOCATION", null), street), 201);
		create(code, "id-types", idTypes("NATIONAL_ID", texts("am", "en")), 201);
		create(code, "calendar", calendar(List.of(holiday("ETHIOPIAN_FIXED", 13, 6), holiday("GREGORIAN_FIXED", 2, 29)),
				List.of(hours(1, "08:00", "12:00"), hours(1, "13:00", "17:00"), hours(2, "08:00", "17:00"))), 201);
		create(code, "legal-privacy-notice", legal("legal-privacy-notice", "am"), 201);
	}

	@Test
	void unknownMissingAndNullPropertiesAreABadRequest() {
		String code = newMarket();
		Map<String, Object> extra = new LinkedHashMap<>(phone("ET"));
		extra.put("secret", "value");
		create(code, "phone", extra, 400);
		create(code, "phone", Map.of("section", "phone"), 400);
		Map<String, Object> nullElement = new LinkedHashMap<>();
		nullElement.put("section", "phone");
		nullElement.put("numberingRegions", java.util.Arrays.asList("ET", null));
		create(code, "phone", nullElement, 400);
		create(code, "phone", body("section", "phone", "numberingRegions", "ET"), 400);
		assertThat(storedVersions(code, "phone")).isZero();
	}

	/** Nested objects are read as strictly as the content itself. */
	@Test
	void nestedUnknownMissingAndWronglyTypedPropertiesAreABadRequest() {
		String code = newMarket();
		Map<String, Object> unknown = addressField("street", "TEXT", 120);
		unknown.put("secret", "value");
		create(code, "address", address(unknown), 400);
		Map<String, Object> missing = addressField("street", "TEXT", 120);
		missing.remove("required");
		create(code, "address", address(missing), 400);
		Map<String, Object> text = addressField("street", "TEXT", 120);
		text.put("required", "true");
		create(code, "address", address(text), 400);
		assertThat(storedVersions(code, "address")).isZero();

		// A value next to a secret's name is not even read.
		Map<String, Object> payments = payments(code);
		secretOf(payments).put("value", "not-a-real-secret");
		create(code, "payments", payments, 400);
		assertThat(storedVersions(code, "payments")).isZero();
	}

	/** A value that looks like a credential is refused wherever it is, and nothing is stored. */
	@Test
	@SuppressWarnings("unchecked")
	void aSecretLookingValueIsRefusedAndNothingIsStored() {
		String code = newMarket();
		Map<String, Object> payments = payments(code);
		secretOf(payments).put("secretName", "markets/" + code.toLowerCase(java.util.Locale.ROOT)
				+ "/9f86d081884c7d659a2feaa0c55ad015");
		assertErrors(create(code, "payments", payments, 422), "/content/gateways/0/credentials/secretName",
				"looks_like_secret");
		Map<String, Object> tax = tax();
		((Map<String, Object>) tax.get("seller")).put("legalName", "Example " + "AbC1".repeat(6));
		assertErrors(create(code, "tax", tax, 422), "/content/seller/legalName", "looks_like_secret");
		assertThat(storedVersions(code, "payments")).isZero();
		assertThat(storedVersions(code, "tax")).isZero();
	}

	/** One 422 lists at most 100 errors (MarketSettingsService.MAX_ERRORS, illustrative). */
	@Test
	@SuppressWarnings("unchecked")
	void a422ListsAtMostAHundredErrors() {
		String code = newMarket();
		String[] regions = new String[150];
		java.util.Arrays.fill(regions, "XX");
		Map<String, Object> problem = create(code, "phone", phone(regions), 422);
		assertThat((List<Object>) problem.get("errors")).hasSize(100);
	}

	/**
	 * The tax, invoice-numbering, payments, payouts and messaging sections: valid content is drafted
	 * and published in a DRAFT market, with its adapter and secret references (never available yet).
	 */
	@Test
	@SuppressWarnings("unchecked")
	void theMoneyAndMessagingSectionsArePublishedWhenValid() {
		String code = newMarket();
		Map<String, Map<String, Object>> contents = moneySections(code);
		contents.forEach((section, content) -> {
			Map<String, Object> draft = create(code, section, content, 201);
			assertThat(draft).as(section).containsEntry("content", content);
			Map<String, Object> published = publish(code, section, draft.get("versionId").toString(), 0, null,
					this.superAdmin, 200)
				.json();
			assertThat(published).as(section).containsEntry("status", "PUBLISHED").containsEntry("inEffect", true);
		});
		Map<String, Object> payments = this.api
			.call(HttpMethod.GET, version(code, "payments", inEffectId(code, "payments")), VERSION, null, this.superAdmin,
					200)
			.json();
		String lower = code.toLowerCase(java.util.Locale.ROOT);
		assertThat((List<Map<String, Object>>) payments.get("references")).containsExactly(
				Map.of("pointer", "/gateways/0/adapter", "kind", "ADAPTER", "name", "fake", "available", false),
				Map.of("pointer", "/gateways/0/credentials", "kind", "SECRET", "name",
						"markets/" + lower + "/payments/fake/api-key", "available", false),
				Map.of("pointer", "/gateways/0/webhookSigningSecret", "kind", "SECRET", "name",
						"markets/" + lower + "/payments/fake/webhook", "available", false));
	}

	/** Each section's key rules over HTTP, each problem at its pointer under /content; nothing is stored. */
	@Test
	@SuppressWarnings("unchecked")
	void theMoneyAndMessagingSectionsAreValidatedAtTheirPointers() {
		String code = newMarket();
		Map<String, Object> tax = tax();
		((List<Map<String, Object>>) tax.get("taxes")).get(0).put("ratePercent", "0");
		assertErrors(create(code, "tax", tax, 422), "/content/taxes/0/ratePercent", "rate_out_of_range");

		Map<String, Object> numbering = invoiceNumbering();
		((List<Map<String, Object>>) numbering.get("series")).get(1).put("prefix", "INV-");
		assertErrors(create(code, "invoice-numbering", numbering, 422), "/content/series/1/prefix", "duplicate_code");

		Map<String, Object> payments = payments(code);
		Map<String, Object> method = ((List<Map<String, Object>>) payments.get("methods")).get(0);
		method.put("routes", List.of(body("gateway", "other")));
		method.put("minimumAmount", body("amount", "1", "currency", "UGX"));
		Map<String, Object> problem = create(code, "payments", payments, 422);
		assertErrors(problem, "/content/methods/0/routes/0/gateway", "unknown_gateway");
		assertErrors(problem, "/content/methods/0/minimumAmount/currency", "currency_mismatch");

		Map<String, Object> payouts = payouts(code);
		((List<Map<String, Object>>) payouts.get("channels")).get(0).put("adapter", "fake");
		assertErrors(create(code, "payouts", payouts, 422), "/content/channels/0/adapter", "adapter_kind_mismatch");

		Map<String, Object> messaging = messaging(code);
		((Map<String, Object>) ((List<Map<String, Object>>) messaging.get("senders")).get(0).get("credentials"))
			.put("secretName", "markets/zz/messaging/sms");
		assertErrors(create(code, "messaging", messaging, 422), "/content/senders/0/credentials/secretName",
				"secret_outside_market");

		List.of("tax", "invoice-numbering", "payments", "payouts", "messaging")
			.forEach(section -> assertThat(storedVersions(code, section)).as(section).isZero());
	}

	/** A module section's code is a section that does not exist (no module registers one yet). */
	@Test
	void unknownSectionsAreNotFound() {
		String code = newMarket();
		this.api.idempotent(HttpMethod.POST, versions(code, "booking"), VERSIONS,
				draftInput(body("section", "booking", "values", Map.of())), this.superAdmin, 404);
		this.api.call(HttpMethod.GET, versions(code, "booking"), VERSIONS, null, this.superAdmin, 404);
	}

	// --- later publication, cancellation and discard ---

	@Test
	@SuppressWarnings("unchecked")
	void aVersionPublishedForLaterIsScheduledUntilCancelledAndADraftCanBeDiscarded() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		Instant later = NOW.plus(Duration.ofDays(1));
		String first = create(code, "phone", phone("ET"), 201).get("versionId").toString();
		assertErrors(publish(code, "phone", first, 0, NOW.minusSeconds(60), this.superAdmin, 422).json(), "/effectiveFrom",
				"in_past");
		Map<String, Object> scheduled = publish(code, "phone", first, 0, later, this.superAdmin, 200).json();
		assertThat(scheduled).containsEntry("status", "PUBLISHED").containsEntry("inEffect", false)
			.containsEntry("effectiveFrom", later.toString());

		Map<String, Map<String, Object>> sections = bySection((List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, settings(code), SETTINGS, null, this.superAdmin, 200)
			.json()
			.get("sections"));
		assertThat((List<Map<String, Object>>) sections.get("phone").get("scheduled")).extracting(v -> v.get("versionId"))
			.containsExactly(first);
		assertThat(packItem(code, "NO_SCHEDULED_SETTINGS_VERSIONS")).containsEntry("status", "FAILED")
			.containsEntry("failures",
					List.of(Map.of("code", "scheduled_version", "section", "phone", "subject", scheduled.get("ref"))));

		// A later version may not take effect before the scheduled one.
		String second = create(code, "phone", phone("ET", "KE"), 201).get("versionId").toString();
		assertErrors(publish(code, "phone", second, 0, null, this.superAdmin, 422).json(), "/effectiveFrom",
				"before_scheduled");

		this.api.idempotent(HttpMethod.POST, version(code, "phone", first) + "/cancellation", VERSION + "/cancellation",
				body("lockVersion", 1), this.superAdmin, 400);
		Map<String, Object> cancelled = this.api
			.idempotent(HttpMethod.POST, version(code, "phone", first) + "/cancellation", VERSION + "/cancellation",
					body("lockVersion", 1, "reason", "Not needed (example)"), this.superAdmin, 200)
			.json();
		assertThat(cancelled).containsEntry("status", "ARCHIVED").containsEntry("decisionReason", "Not needed (example)");
		assertThat(packItem(code, "NO_SCHEDULED_SETTINGS_VERSIONS")).containsEntry("status", "PASSED");

		Map<String, Object> discarded = this.api
			.idempotent(HttpMethod.POST, version(code, "phone", second) + "/discard", VERSION + "/discard",
					body("lockVersion", 0), this.superAdmin, 200)
			.json();
		assertThat(discarded).containsEntry("status", "DISCARDED");
		assertThat(actions(marketId, second)).containsExactly("config.version.created", "config.version.discarded");
		assertThat(actions(marketId, first)).contains("config.version.archived");

		// The version in effect cannot be cancelled: publish a new one instead.
		String general = inEffectId(code, "general");
		assertProblem(this.api.idempotent(HttpMethod.POST, version(code, "general", general) + "/cancellation",
				VERSION + "/cancellation", body("lockVersion", 1, "reason", "Example"), this.superAdmin, 409).json(),
				"config-version-state-conflict");
	}

	/** A version superseded by a later one has taken effect: it cannot be cancelled. */
	@Test
	void aSupersededVersionCannotBeCancelled() {
		String code = newMarket();
		String first = create(code, "phone", phone("ET"), 201).get("versionId").toString();
		publish(code, "phone", first, 0, null, this.superAdmin, 200);
		this.clock.fixAt(NOW.plusSeconds(60));
		String second = create(code, "phone", phone("ET", "KE"), 201).get("versionId").toString();
		publish(code, "phone", second, 0, null, this.superAdmin, 200);
		assertThat(inEffectId(code, "phone")).isEqualTo(second);
		assertProblem(this.api.idempotent(HttpMethod.POST, version(code, "phone", first) + "/cancellation",
				VERSION + "/cancellation", body("lockVersion", 1, "reason", "Example"), this.superAdmin, 409).json(),
				"config-version-state-conflict");
	}

	// --- approval (Q4) ---

	@Test
	void aDraftMarketNeedsNoApproval() {
		String code = newMarket();
		String id = create(code, "general", MarketSetupFixtures.general(), 201).get("versionId").toString();
		assertProblem(submit(code, "general", id, 0, null, this.superAdmin, 409).json(), "config-version-state-conflict");
		publish(code, "general", id, 0, null, this.superAdmin, 200);
	}

	@Test
	@SuppressWarnings("unchecked")
	void onALiveMarketMoneySectionsNeedAnotherStaffMembersApproval() {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		makeLive(marketId);
		String maker = token(List.of(code), MAKER);
		String checker = token(List.of(code), "markets.view-setup", "markets.approve-settings");
		String publisher = token(List.of(code), "markets.view-setup", "markets.manage-setup", "markets.publish-settings");

		Map<String, Map<String, Object>> sections = bySection((List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, settings(code), SETTINGS, null, maker, 200)
			.json()
			.get("sections"));
		assertThat(sections).allSatisfy((section, value) -> assertThat(value.get("approvalRequired"))
			.as(section)
			.isEqualTo(List.of("general", "tax", "invoice-numbering", "payments", "payouts").contains(section)));

		// Q3: the currency of a LIVE market never changes.
		Map<String, Object> otherCurrency = MarketSetupFixtures.general();
		otherCurrency.put("defaultCurrency", "UGX");
		assertErrors(create(code, "general", otherCurrency, maker, 422), "/content/defaultCurrency", "fixed_when_live");

		String id = create(code, "general", MarketSetupFixtures.general(), maker, 201).get("versionId").toString();
		assertProblem(publish(code, "general", id, 0, null, maker, 409).json(), "config-approval-required");
		Map<String, Object> pending = submit(code, "general", id, 0, "Please check (example)", maker, 200).json();
		assertThat(pending).containsEntry("status", "PENDING_APPROVAL").containsEntry("lockVersion", 1);

		// The maker never approves their own change, even holding the approve permission.
		decide(code, "general", id, body("lockVersion", 1, "decision", "APPROVE"), maker, 403);
		decide(code, "general", id, body("lockVersion", 1, "decision", "REJECT", "reason", "Own change (example)"),
				maker, 403);
		// Approving needs the approve permission.
		decide(code, "general", id, body("lockVersion", 1, "decision", "APPROVE"), publisher, 403);
		decide(code, "general", id, body("lockVersion", 1, "decision", "REJECT"), checker, 400);
		Map<String, Object> approved = decide(code, "general", id, body("lockVersion", 1, "decision", "APPROVE"), checker,
				200)
			.json();
		assertThat(approved).containsEntry("status", "PUBLISHED").containsEntry("inEffect", true);
		assertThat(actions(marketId, id)).containsExactly("config.version.created", "config.version.submitted",
				"config.version.approved");
		assertThat(timeline(marketId, id)).extracting(StatusHistoryEntry::newStatus)
			.containsExactly("DRAFT", "PENDING_APPROVAL", "PUBLISHED");

		// A section that needs no approval is published directly, and cannot be submitted.
		String phone = create(code, "phone", phone("ET"), maker, 201).get("versionId").toString();
		assertProblem(submit(code, "phone", phone, 0, null, maker, 409).json(), "config-version-state-conflict");
		publish(code, "phone", phone, 0, null, maker, 200);

		// A requested time that passed before the decision is refused; the checker can reject.
		String next = create(code, "general", MarketSetupFixtures.general(), maker, 201).get("versionId").toString();
		submit(code, "general", next, 0, NOW.plus(Duration.ofHours(1)), null, maker, 200);
		Instant afterwards = NOW.plus(Duration.ofHours(2));
		this.clock.fixAt(afterwards);
		String laterChecker = token(afterwards, List.of(code), "markets.view-setup", "markets.approve-settings");
		assertErrors(decide(code, "general", next, body("lockVersion", 1, "decision", "APPROVE"), laterChecker, 422)
			.json(), "/decision", "effective-time-passed");
		Map<String, Object> rejected = decide(code, "general", next,
				body("lockVersion", 1, "decision", "REJECT", "reason", "Submit again (example)"), laterChecker, 200)
			.json();
		assertThat(rejected).containsEntry("status", "REJECTED").containsEntry("decisionReason", "Submit again (example)");
	}

	/**
	 * Q4 on a LIVE market: tax, invoice-numbering, payments and payouts are published only through a
	 * checker's approval; messaging is published directly.
	 */
	@Test
	void onALiveMarketTheMoneySectionsNeedApprovalAndMessagingDoesNot() {
		String code = newMarket();
		makeLive(this.fixtures.marketId(code));
		String maker = token(List.of(code), MAKER);
		String checker = token(List.of(code), "markets.view-setup", "markets.approve-settings");
		Map<String, Map<String, Object>> contents = moneySections(code);
		for (String section : List.of("tax", "invoice-numbering", "payments", "payouts")) {
			String id = create(code, section, contents.get(section), maker, 201).get("versionId").toString();
			assertProblem(publish(code, section, id, 0, null, maker, 409).json(), "config-approval-required");
			submit(code, section, id, 0, "Please check (example)", maker, 200);
			decide(code, section, id, body("lockVersion", 1, "decision", "APPROVE"), maker, 403);
			assertThat(decide(code, section, id, body("lockVersion", 1, "decision", "APPROVE"), checker, 200).json())
				.as(section)
				.containsEntry("status", "PUBLISHED");
		}
		String messaging = create(code, "messaging", contents.get("messaging"), maker, 201).get("versionId").toString();
		assertProblem(submit(code, "messaging", messaging, 0, null, maker, 409).json(), "config-version-state-conflict");
		publish(code, "messaging", messaging, 0, null, maker, 200);
	}

	/**
	 * A settings write takes the market row FOR SHARE first: one that arrives while the go-live path
	 * holds it FOR UPDATE waits, and then applies the rules of the market's new status (LIVE, where
	 * {@code general} needs approval).
	 */
	@Test
	void aPublicationWaitsForGoLiveAndThenNeedsApproval() throws Exception {
		String code = newMarket();
		UUID marketId = this.fixtures.marketId(code);
		String staff = token(List.of(code), MAKER);
		String id = create(code, "general", MarketSetupFixtures.general(), staff, 201).get("versionId").toString();
		CountDownLatch locked = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		CompletableFuture<Void> goLive = CompletableFuture.runAsync(() -> this.transactions.executeWithoutResult(tx -> {
			this.jdbc.sql("select id from markets where id = :id for update").param("id", marketId).query(UUID.class).single();
			locked.countDown();
			await(release);
			this.jdbc.sql("update markets set active = true, live_since = :at where id = :id")
				.param("at", java.sql.Timestamp.from(NOW))
				.param("id", marketId)
				.update();
		}));
		assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
		CompletableFuture<IdentityApi.Answer> publication = CompletableFuture
			.supplyAsync(() -> this.api.raw().exchange(HttpMethod.POST, version(code, "general", id) + "/publication",
					body("lockVersion", 0), null, staff, key()));
		awaitLockWait();
		release.countDown();
		goLive.get(10, TimeUnit.SECONDS);
		IdentityApi.Answer answer = publication.get(20, TimeUnit.SECONDS);
		assertThat(answer.status()).as(answer.body()).isEqualTo(409);
		assertThat(answer.string("type")).isEqualTo("urn:home-service:problem:config-approval-required");
	}

	// --- helpers ---

	private String newMarket() {
		String code = this.fixtures.unusedCode();
		String id = this.api
			.idempotent(HttpMethod.POST, MARKETS, MARKETS, MarketSetupFixtures.marketInput(code), this.superAdmin, 201)
			.string("id");
		this.created.add(UUID.fromString(id));
		return code;
	}

	/** Takes the market LIVE by SQL (fixture); {@link #tearDown} takes it back to DRAFT. */
	private void makeLive(UUID marketId) {
		this.jdbc.sql("update markets set active = true, live_since = :at where id = :id")
			.param("at", java.sql.Timestamp.from(NOW))
			.param("id", marketId)
			.update();
	}

	private Map<String, Object> create(String code, String section, Map<String, Object> content, int status) {
		return create(code, section, content, this.superAdmin, status);
	}

	private Map<String, Object> create(String code, String section, Map<String, Object> content, String token,
			int status) {
		return this.api.idempotent(HttpMethod.POST, versions(code, section), VERSIONS, draftInput(content), token, status)
			.json();
	}

	private IdentityApi.Answer publish(String code, String section, String id, int lockVersion,
			Instant effectiveFrom, String token, int status) {
		Map<String, Object> body = body("lockVersion", lockVersion);
		if (effectiveFrom != null) {
			body.put("effectiveFrom", effectiveFrom.toString());
		}
		return this.api.idempotent(HttpMethod.POST, version(code, section, id) + "/publication", VERSION + "/publication",
				body, token, status);
	}

	private IdentityApi.Answer submit(String code, String section, String id, int lockVersion, String note,
			String token, int status) {
		return submit(code, section, id, lockVersion, null, note, token, status);
	}

	private IdentityApi.Answer submit(String code, String section, String id, int lockVersion, Instant effectiveFrom,
			String note, String token, int status) {
		Map<String, Object> body = body("lockVersion", lockVersion);
		if (effectiveFrom != null) {
			body.put("effectiveFrom", effectiveFrom.toString());
		}
		if (note != null) {
			body.put("note", note);
		}
		return this.api.idempotent(HttpMethod.POST, version(code, section, id) + "/submission", VERSION + "/submission",
				body, token, status);
	}

	private IdentityApi.Answer decide(String code, String section, String id, Map<String, Object> decision,
			String token, int status) {
		return this.api.idempotent(HttpMethod.POST, version(code, section, id) + "/decision", VERSION + "/decision",
				decision, token, status);
	}

	@SuppressWarnings("unchecked")
	private String inEffectId(String code, String section) {
		Map<String, Object> sections = bySection((List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, settings(code), SETTINGS, null, this.superAdmin, 200)
			.json()
			.get("sections")).get(section);
		return ((Map<String, Object>) sections.get("inEffect")).get("versionId").toString();
	}

	@SuppressWarnings("unchecked")
	private Map<String, Object> packItem(String code, String item) {
		List<Map<String, Object>> items = (List<Map<String, Object>>) this.api
			.call(HttpMethod.GET, MARKETS + "/" + code + "/pack", PACK, null, this.superAdmin, 200)
			.json()
			.get("items");
		return items.stream().filter(each -> item.equals(each.get("code"))).findFirst().orElseThrow();
	}

	private List<String> actions(UUID marketId, String versionId) {
		return MarketScope.call(marketId,
				() -> this.audit.entriesFor(marketId, ConfigVersionLifecycle.RECORD_TYPE, versionId))
			.stream()
			.map(AuditEntry::action)
			.toList();
	}

	private List<StatusHistoryEntry> timeline(UUID marketId, String versionId) {
		return MarketScope.call(marketId,
				() -> this.history.timeline(marketId, ConfigVersionLifecycle.RECORD_TYPE, UUID.fromString(versionId)));
	}

	private long storedVersions(String code, String section) {
		return this.jdbc.sql("select count(*) from config_versions where market_id = :m and config_type = :type")
			.param("m", this.fixtures.marketId(code))
			.param("type", "markets." + section)
			.query(Long.class)
			.single();
	}

	private String token(List<String> markets, String... permissions) {
		return token(NOW, markets, permissions);
	}

	private String token(Instant signedInAt, List<String> markets, String... permissions) {
		return this.identity.staffToken(this.identity.staffUser("test-settings-" + UuidV7.next(), markets, permissions),
				signedInAt);
	}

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
		throw new AssertionError("No backend waited for the market row lock");
	}

	private static void await(CountDownLatch latch) {
		try {
			assertThat(latch.await(20, TimeUnit.SECONDS)).isTrue();
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private static String settings(String code) {
		return MARKETS + "/" + code + "/settings";
	}

	private static String versions(String code, String section) {
		return settings(code) + "/" + section + "/versions";
	}

	private static String version(String code, String section, String id) {
		return versions(code, section) + "/" + id;
	}

	private static Map<String, Object> draftInput(Map<String, Object> content) {
		return body("changeSummary", "Example change", "content", content);
	}

	private static Map<String, Object> phone(String... regions) {
		return body("section", "phone", "numberingRegions", List.of(regions));
	}

	private static List<Map<String, Object>> texts(String... languages) {
		List<Map<String, Object>> texts = new ArrayList<>();
		for (String language : languages) {
			texts.add(body("language", language, "text", "Example", "needsReview", !"en".equals(language)));
		}
		return texts;
	}

	private static Map<String, Object> addressField(String key, String inputType, Integer maxLength) {
		Map<String, Object> field = body("key", key, "inputType", inputType, "required", true);
		if (maxLength != null) {
			field.put("maxLength", maxLength);
		}
		field.put("labels", texts("am", "en"));
		return field;
	}

	@SafeVarargs
	private static Map<String, Object> address(Map<String, Object>... fields) {
		return body("section", "address", "fields", List.of(fields));
	}

	private static Map<String, Object> idTypes(String code, List<Map<String, Object>> names) {
		return body("section", "id-types", "types", List.of(body("code", code, "names", names, "active", true)));
	}

	private static Map<String, Object> holiday(String rule, int month, int day) {
		return body("code", "HOLIDAY_" + rule + "_" + month + "_" + day, "names", texts("am", "en"), "dateRule", rule,
				"month", month, "day", day, "active", true, "illustrative", true);
	}

	private static Map<String, Object> hours(int dayOfWeek, String opensAt, String closesAt) {
		return body("dayOfWeek", dayOfWeek, "opensAt", opensAt, "closesAt", closesAt);
	}

	private static Map<String, Object> calendar(List<Map<String, Object>> holidays, List<Map<String, Object>> hours) {
		return body("section", "calendar", "holidays", holidays, "businessHours", hours, "businessHoursIllustrative", true);
	}

	private static Map<String, Object> legal(String section, String language) {
		return body("section", section, "texts",
				List.of(body("language", language, "title", "Example terms", "body", "Example text (illustrative).",
						"needsReview", true)));
	}

	/** Valid content of the tax, invoice-numbering, payments, payouts and messaging sections (ILLUSTRATIVE). */
	private static Map<String, Map<String, Object>> moneySections(String code) {
		Map<String, Map<String, Object>> contents = new LinkedHashMap<>();
		contents.put("tax", tax());
		contents.put("invoice-numbering", invoiceNumbering());
		contents.put("payments", payments(code));
		contents.put("payouts", payouts(code));
		contents.put("messaging", messaging(code));
		return contents;
	}

	private static Map<String, Object> tax() {
		Map<String, Object> vat = body("code", "VAT", "kind", "VAT", "names", texts("am", "en"), "ratePercent", "15",
				"appliesTo", "CUSTOMER_CHARGES", "includedInPrice", true, "active", true);
		Map<String, Object> withholding = body("code", "WHT", "kind", "WITHHOLDING", "names", texts("am", "en"),
				"ratePercent", "2.5", "appliesTo", "PROVIDER_PAYOUTS", "includedInPrice", false, "roundingMode", "HALF_UP",
				"active", true);
		return body("section", "tax", "illustrative", true, "seller",
				body("legalName", "Example Services Ltd (example)", "taxRegistrationNumber", "TIN 0001"), "taxes",
				new ArrayList<>(List.of(vat, withholding)));
	}

	private static Map<String, Object> invoiceNumbering() {
		return body("section", "invoice-numbering", "illustrative", true, "series",
				new ArrayList<>(List.of(body("series", "INVOICE", "prefix", "INV-", "minimumDigits", 6, "firstNumber", 1),
						body("series", "CREDIT_NOTE", "prefix", "CN-", "minimumDigits", 6, "firstNumber", 1))));
	}

	private static Map<String, Object> secret(String code, String name) {
		return body("secretName", "markets/" + code.toLowerCase(java.util.Locale.ROOT) + "/" + name);
	}

	private static Map<String, Object> payments(String code) {
		Map<String, Object> gateway = body("code", "main", "adapter", "fake", "enabled", true, "credentials",
				secret(code, "payments/fake/api-key"), "webhookSigningSecret", secret(code, "payments/fake/webhook"));
		Map<String, Object> wallet = body("code", "fake-wallet", "enabled", true, "group", "MOBILE_MONEY", "names",
				texts("am", "en"), "iconUrl", "https://static.example.test/payment-methods/fake-wallet.svg",
				"customerAction", "APPROVE_ON_PHONE", "requiresPhoneNumber", true, "customerActionTimeoutSeconds", 180,
				"minimumAmount", body("amount", "1.00", "currency", "ETB"), "maximumAmount",
				body("amount", "100000.00", "currency", "ETB"), "routes", List.of(body("gateway", "main")));
		return body("section", "payments", "feeTreatment", "ABSORBED", "gateways", new ArrayList<>(List.of(gateway)),
				"methods", new ArrayList<>(List.of(wallet)));
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> secretOf(Map<String, Object> payments) {
		return (Map<String, Object>) ((List<Map<String, Object>>) payments.get("gateways")).get(0).get("credentials");
	}

	private static Map<String, Object> payouts(String code) {
		return body("section", "payouts", "channels", new ArrayList<>(List.of(
				body("code", "mobile", "kind", "MOBILE_MONEY", "names", texts("am", "en"), "adapter", "fake-payout",
						"enabled", true, "credentials", secret(code, "payouts/mobile")),
				body("code", "bank-file", "kind", "BANK_FILE", "names", texts("am", "en"), "adapter", "fake-payout",
						"enabled", true))));
	}

	private static Map<String, Object> messaging(String code) {
		return body("section", "messaging", "senders", new ArrayList<>(List.of(body("channel", "SMS", "adapter", "fake-sms",
				"senderId", "EXAMPLE", "enabled", true, "credentials", secret(code, "messaging/sms")))));
	}

	private static Map<String, Map<String, Object>> bySection(List<Map<String, Object>> sections) {
		Map<String, Map<String, Object>> byCode = new LinkedHashMap<>();
		sections.forEach(section -> byCode.put((String) section.get("section"), section));
		return byCode;
	}

	private static void assertProblem(Map<String, Object> problem, String type) {
		assertThat(problem).containsEntry("type", "urn:home-service:problem:" + type);
	}

	@SuppressWarnings("unchecked")
	private static void assertErrors(Map<String, Object> problem, String pointer, String code) {
		assertThat((List<Map<String, Object>>) problem.get("errors")).as(String.valueOf(problem))
			.contains(Map.of("pointer", pointer, "code", code));
	}

}
