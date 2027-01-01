package com.homeservice.api.promotions;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

/**
 * The promotion-code and service credit endpoints answer exactly as {@code contracts/openapi/modules/promotions.yaml}
 * says: the documented status, media type and headers, and a body that matches the documented
 * schema (no missing and no undocumented fields), for staff with and without the permissions and
 * for the paying customer. Every documented example of an implemented operation matches its schema
 * too. Names, codes and numbers are fake; amounts are illustrative.
 */
@IntegrationTest
class PromotionsContractIntegrationTest {

	static final Instant NOW = Instant.parse("2029-05-02T07:00:00Z");

	static final String PROMOTIONS = "/api/v1/admin/promotions";

	static final String PROMOTION = PROMOTIONS + "/{promotionId}";

	static final String MY = "/api/v1/invoices/{invoiceId}/discounts";

	static final String GRANTS = "/api/v1/admin/customers/{customerId}/service-credit-grants";

	static final String CREDITS = "/api/v1/admin/customers/{customerId}/service-credits";

	static final String DECISION = "/api/v1/admin/service-credit-grants/{grantId}/decision";

	static final String REVOCATION = "/api/v1/admin/service-credit-grants/{grantId}/revocation";

	static final String MY_CREDITS = "/api/v1/customer/service-credits";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	TestClock clock;

	@Autowired
	PromotionsProperties properties;

	private final OpenApiContract contract = OpenApiContract.load();

	PromotionsFixtures fixtures;

	IdentityTestData identity;

	IdentityApi api;

	String maker;

	String checker;

	String viewer;

	String invoiceViewer;

	String billingOnly;

	String creditViewer;

	String creditMaker;

	String creditChecker;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new PromotionsFixtures(this.context);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.maker = this.identity.staffToken(this.identity.staffUser("test-promo-maker-" + suffix(),
				List.of("ET"), "promotions.view-promotions", "promotions.manage-promotions"), NOW);
		this.checker = this.identity.staffToken(this.identity.staffUser("test-promo-checker-" + suffix(),
				List.of("ET"), "promotions.view-promotions", "promotions.manage-promotions",
				"promotions.approve-promotions"), NOW);
		this.viewer = this.identity.staffToken(
				this.identity.staffUser("test-promo-viewer-" + suffix(), List.of("ET"), "promotions.view-promotions"),
				NOW);
		this.invoiceViewer = this.identity.staffToken(this.identity.staffUser("test-promo-invoices-" + suffix(),
				List.of("ET"), "promotions.view-promotions", "billing.view-invoices"), NOW);
		this.billingOnly = this.identity.staffToken(
				this.identity.staffUser("test-promo-billing-" + suffix(), List.of("ET"), "billing.view-invoices"), NOW);
		this.creditViewer = this.identity.staffToken(this.identity.staffUser("test-credit-viewer-" + suffix(),
				List.of("ET"), "promotions.view-service-credits"), NOW);
		this.creditMaker = this.identity.staffToken(this.identity.staffUser("test-credit-maker-" + suffix(),
				List.of("ET"), "promotions.view-service-credits", "promotions.grant-service-credits"), NOW);
		this.creditChecker = this.identity.staffToken(this.identity.staffUser("test-credit-checker-" + suffix(),
				List.of("ET"), "promotions.view-service-credits", "promotions.grant-service-credits",
				"promotions.approve-service-credits"), NOW);
		this.api = new IdentityApi(this.port);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@Test
	void thePromotionLifecycleMatchesTheContract() {
		String code = PromotionsFixtures.uniqueCode("CONTRACT");
		Map<String, Object> input = input(code);
		String key = "test-" + UuidV7.next();

		call(HttpMethod.POST, PROMOTIONS, PROMOTIONS, input, this.maker, Map.of(), 400);
		call(HttpMethod.POST, PROMOTIONS, PROMOTIONS, input, this.viewer, Map.of("Idempotency-Key", key), 403);
		call(HttpMethod.POST, PROMOTIONS, PROMOTIONS, input, null, Map.of("Idempotency-Key", key), 401);
		Map<String, Object> created = call(HttpMethod.POST, PROMOTIONS, PROMOTIONS, input, this.maker,
				Map.of("Idempotency-Key", key), 201)
			.json();
		String id = (String) created.get("id");
		this.fixtures.track(UUID.fromString(id));
		assertThat(created.get("status")).isEqualTo("DRAFT");
		assertThat(call(HttpMethod.POST, PROMOTIONS, PROMOTIONS, input, this.maker, Map.of("Idempotency-Key", key), 201)
			.json()
			.get("id")).isEqualTo(id);
		Map<String, Object> taken = new LinkedHashMap<>(input);
		taken.put("names", List.of(Map.of("language", "en", "name", "Test other")));
		// The key again with another request: refused; a new key with the same code: code_taken.
		call(HttpMethod.POST, PROMOTIONS, PROMOTIONS, taken, this.maker, Map.of("Idempotency-Key", key), 422);
		Map<String, Object> codeTaken = call(HttpMethod.POST, PROMOTIONS, PROMOTIONS, taken, this.maker,
				Map.of("Idempotency-Key", "test-" + UuidV7.next()), 422)
			.json();
		assertThat(codeTaken.toString()).contains("code_taken");

		String path = PROMOTIONS + "/" + id;
		call(HttpMethod.GET, PROMOTIONS, PROMOTIONS, null, this.viewer, 200);
		call(HttpMethod.GET, PROMOTIONS, PROMOTIONS + "?status=DRAFT&kind=CODE&limit=1", null, this.viewer, 200);
		call(HttpMethod.GET, PROMOTIONS, PROMOTIONS + "?cursor=not-a-cursor", null, this.viewer, 400);
		call(HttpMethod.GET, PROMOTIONS, PROMOTIONS, null, this.billingOnly, 403);
		call(HttpMethod.GET, PROMOTION, path, null, this.viewer, 200);
		call(HttpMethod.GET, PROMOTION, PROMOTIONS + "/" + UuidV7.next(), null, this.viewer, 404);

		Map<String, Object> update = new LinkedHashMap<>(input);
		update.remove("kind");
		update.put("lockVersion", created.get("lockVersion"));
		update.put("names", List.of(Map.of("language", "en", "name", "Test discount renamed")));
		Map<String, Object> updated = call(HttpMethod.PUT, PROMOTION, path, update, this.maker, 200).json();
		assertThat(updated.get("lockVersion")).isNotEqualTo(created.get("lockVersion"));
		update.put("names", List.of(Map.of("language", "en", "name", "Test discount stale")));
		call(HttpMethod.PUT, PROMOTION, path, update, this.maker, 409);
		call(HttpMethod.PUT, PROMOTION, path, update, this.viewer, 403);

		Map<String, Object> submitted = call(HttpMethod.POST, PROMOTION + "/submission", path + "/submission",
				Map.of("lockVersion", updated.get("lockVersion")), this.maker, 200)
			.json();
		assertThat(submitted.get("status")).isEqualTo("PENDING_APPROVAL");
		Map<String, Object> approve = Map.of("lockVersion", submitted.get("lockVersion"), "decision", "APPROVE");
		call(HttpMethod.POST, PROMOTION + "/decision", path + "/decision", approve, this.maker, 403);
		call(HttpMethod.POST, PROMOTION + "/decision", path + "/decision",
				Map.of("lockVersion", submitted.get("lockVersion"), "decision", "REJECT"), this.checker, 422);
		Map<String, Object> active = call(HttpMethod.POST, PROMOTION + "/decision", path + "/decision", approve,
				this.checker, 200)
			.json();
		assertThat(active.get("status")).isEqualTo("ACTIVE");

		Map<String, Object> paused = call(HttpMethod.POST, PROMOTION + "/pause", path + "/pause",
				Map.of("lockVersion", active.get("lockVersion"), "note", "Test note"), this.maker, 200)
			.json();
		call(HttpMethod.POST, PROMOTION + "/pause", path + "/pause", Map.of("lockVersion", paused.get("lockVersion")),
				this.maker, 409);
		Map<String, Object> resumed = call(HttpMethod.POST, PROMOTION + "/resumption", path + "/resumption",
				Map.of("lockVersion", paused.get("lockVersion")), this.maker, 200)
			.json();

		// The customer applies the code at checkout and removes it again.
		IdentityApi.Answer payer = signIn("+251900000611");
		UUID payerId = UUID.fromString(payer.string("accountId"));
		this.fixtures.trackCustomer(payerId);
		String customer = payer.string("accessToken");
		InvoiceView invoice = this.fixtures.visitInvoice(payerId, "1250.00");
		String mine = "/api/v1/invoices/" + invoice.id() + "/discounts";
		IdentityApi.Answer panel = call(HttpMethod.GET, MY, mine, null, customer, 200);
		assertThat(panel.headers().getCacheControl()).isEqualTo("no-store");
		call(HttpMethod.GET, MY, "/api/v1/invoices/" + UuidV7.next() + "/discounts", null, customer, 404);
		call(HttpMethod.GET, MY, mine, null, null, 401);
		call(HttpMethod.POST, MY + "/promotion-code", mine + "/promotion-code", Map.of("code", "no such code"), customer,
				400);
		call(HttpMethod.POST, MY + "/promotion-code", mine + "/promotion-code", Map.of("code", "NOSUCHCODE"), customer,
				422);
		Map<String, Object> held = call(HttpMethod.POST, MY + "/promotion-code", mine + "/promotion-code",
				Map.of("code", code.toLowerCase(Locale.ROOT)), customer, 201)
			.json();
		assertThat(held.get("amountToPay")).isEqualTo(Map.of("amount", "1125.00", "currency", "ETB"));
		call(HttpMethod.POST, MY + "/promotion-code", mine + "/promotion-code", Map.of("code", code), customer, 200);
		@SuppressWarnings("unchecked")
		List<Map<String, Object>> discounts = (List<Map<String, Object>>) held.get("discounts");
		String discountId = (String) discounts.getFirst().get("id");

		call(HttpMethod.GET, PROMOTION + "/redemptions", path + "/redemptions", null, this.viewer, 200);
		call(HttpMethod.GET, "/api/v1/admin/invoices/{invoiceId}/discounts",
				"/api/v1/admin/invoices/" + invoice.id() + "/discounts", null, this.invoiceViewer, 200);
		call(HttpMethod.GET, "/api/v1/admin/invoices/{invoiceId}/discounts",
				"/api/v1/admin/invoices/" + invoice.id() + "/discounts", null, this.viewer, 403);

		call(HttpMethod.DELETE, MY + "/{discountId}", mine + "/" + UuidV7.next(), null, customer, 404);
		Map<String, Object> removed = call(HttpMethod.DELETE, MY + "/{discountId}", mine + "/" + discountId, null,
				customer, 200)
			.json();
		assertThat((List<?>) removed.get("discounts")).isEmpty();

		Map<String, Object> ended = call(HttpMethod.POST, PROMOTION + "/ending", path + "/ending",
				Map.of("lockVersion", resumed.get("lockVersion")), this.maker, 200)
			.json();
		assertThat(ended.get("status")).isEqualTo("ENDED");
		call(HttpMethod.POST, PROMOTION + "/withdrawal", path + "/withdrawal",
				Map.of("lockVersion", ended.get("lockVersion")), this.maker, 409);
	}

	@Test
	void anotherCustomersInvoiceIs404AndTooManyCodesAre429WithRetryAfter() {
		IdentityApi.Answer payer = signIn("+251900000612");
		UUID payerId = UUID.fromString(payer.string("accountId"));
		this.fixtures.trackCustomer(payerId);
		String customer = payer.string("accessToken");
		UUID strangerId = this.fixtures.newPayer();
		InvoiceView theirs = this.fixtures.visitInvoice(strangerId, "1250.00");
		String theirPath = "/api/v1/invoices/" + theirs.id() + "/discounts";
		call(HttpMethod.GET, MY, theirPath, null, customer, 404);
		call(HttpMethod.POST, MY + "/promotion-code", theirPath + "/promotion-code", Map.of("code", "NOSUCHCODE"),
				customer, 404);

		InvoiceView invoice = this.fixtures.visitInvoice(payerId, "1250.00");
		String mine = "/api/v1/invoices/" + invoice.id() + "/discounts/promotion-code";
		int limit = this.properties.market("ET").orElseThrow().codeAttemptsPerHour();
		for (int i = 0; i < limit; i++) {
			call(HttpMethod.POST, MY + "/promotion-code", mine, Map.of("code", "NOSUCHCODE" + i), customer, 422);
		}
		IdentityApi.Answer throttled = call(HttpMethod.POST, MY + "/promotion-code", mine,
				Map.of("code", "NOSUCHCODE"), customer, 429);
		assertThat(throttled.headers().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("3600");
	}

	@Test
	void theServiceCreditEndpointsMatchTheContract() {
		IdentityApi.Answer payer = signIn("+251900000613");
		UUID payerId = UUID.fromString(payer.string("accountId"));
		this.fixtures.trackCustomer(payerId);
		String customer = payer.string("accessToken");
		String grants = "/api/v1/admin/customers/" + payerId + "/service-credit-grants";
		String credits = "/api/v1/admin/customers/" + payerId + "/service-credits";
		Map<String, Object> small = Map.of("amount", Map.of("amount", "100.00", "currency", "ETB"), "reason",
				"SERVICE_ISSUE");
		Map<String, Object> large = Map.of("amount", Map.of("amount", "600.00", "currency", "ETB"), "reason", "DELAY",
				"note", "Test note");
		String key = "test-" + UuidV7.next();

		call(HttpMethod.POST, GRANTS, grants, small, this.creditMaker, Map.of(), 400);
		call(HttpMethod.POST, GRANTS, grants, small, this.creditViewer, Map.of("Idempotency-Key", key), 403);
		call(HttpMethod.POST, GRANTS, grants, small, null, Map.of("Idempotency-Key", key), 401);
		call(HttpMethod.POST, GRANTS, grants, Map.of("amount", Map.of("amount", "10.005", "currency", "ETB"), "reason",
				"OTHER"), this.creditMaker, Map.of("Idempotency-Key", "test-" + UuidV7.next()), 422);
		Map<String, Object> active = call(HttpMethod.POST, GRANTS, grants, small, this.creditMaker,
				Map.of("Idempotency-Key", key), 201)
			.json();
		assertThat(active.get("status")).isEqualTo("ACTIVE");
		assertThat(call(HttpMethod.POST, GRANTS, grants, small, this.creditMaker, Map.of("Idempotency-Key", key), 201)
			.json()
			.get("id")).isEqualTo(active.get("id"));
		call(HttpMethod.POST, GRANTS, grants, large, this.creditMaker, Map.of("Idempotency-Key", key), 422);
		Map<String, Object> pending = call(HttpMethod.POST, GRANTS, grants, large, this.creditMaker,
				Map.of("Idempotency-Key", "test-" + UuidV7.next()), 201)
			.json();
		assertThat(pending.get("status")).isEqualTo("PENDING_APPROVAL");
		Map<String, Object> ownGrant = call(HttpMethod.POST, GRANTS, grants, large, this.creditChecker,
				Map.of("Idempotency-Key", "test-" + UuidV7.next()), 201)
			.json();

		String decision = "/api/v1/admin/service-credit-grants/" + pending.get("id") + "/decision";
		Map<String, Object> approve = Map.of("lockVersion", pending.get("lockVersion"), "decision", "APPROVE");
		call(HttpMethod.POST, DECISION, decision, approve, this.creditMaker, 403);
		call(HttpMethod.POST, DECISION, "/api/v1/admin/service-credit-grants/" + ownGrant.get("id") + "/decision",
				Map.of("lockVersion", ownGrant.get("lockVersion"), "decision", "APPROVE"), this.creditChecker, 403);
		call(HttpMethod.POST, DECISION, decision, Map.of("lockVersion", pending.get("lockVersion"), "decision", "REJECT"),
				this.creditChecker, 400);
		call(HttpMethod.POST, DECISION, "/api/v1/admin/service-credit-grants/" + UuidV7.next() + "/decision", approve,
				this.creditChecker, 404);
		Map<String, Object> approved = call(HttpMethod.POST, DECISION, decision, approve, this.creditChecker, 200).json();
		assertThat(approved.get("status")).isEqualTo("ACTIVE");
		call(HttpMethod.POST, DECISION, decision, Map.of("lockVersion", approved.get("lockVersion"), "decision", "APPROVE"),
				this.creditChecker, 409);

		Map<String, Object> staffView = call(HttpMethod.GET, CREDITS, credits, null, this.creditViewer, 200).json();
		assertThat(staffView.get("available")).isEqualTo(Map.of("amount", "700.00", "currency", "ETB"));
		call(HttpMethod.GET, CREDITS, credits, null, this.viewer, 403);
		IdentityApi.Answer mine = call(HttpMethod.GET, MY_CREDITS, MY_CREDITS, null, customer, 200);
		assertThat(mine.headers().getCacheControl()).isEqualTo("no-store");
		call(HttpMethod.GET, MY_CREDITS, MY_CREDITS, null, null, 401);
		call(HttpMethod.GET, MY_CREDITS, MY_CREDITS, null, this.creditViewer, 403);

		// The customer uses credit at checkout, recalculates it and has nothing left for another invoice.
		InvoiceView invoice = this.fixtures.visitInvoice(payerId, "1250.00");
		String use = "/api/v1/invoices/" + invoice.id() + "/discounts/service-credit";
		call(HttpMethod.POST, MY + "/service-credit", use, Map.of("maximumAmount", Map.of("amount", "1.005", "currency",
				"ETB")), customer, 422);
		Map<String, Object> held = call(HttpMethod.POST, MY + "/service-credit", use,
				Map.of("maximumAmount", Map.of("amount", "150.00", "currency", "ETB")), customer, 201)
			.json();
		assertThat(held.get("amountToPay")).isEqualTo(Map.of("amount", "1100.00", "currency", "ETB"));
		Map<String, Object> all = call(HttpMethod.POST, MY + "/service-credit", use, Map.of(), customer, 200).json();
		assertThat(all.get("amountToPay")).isEqualTo(Map.of("amount", "550.00", "currency", "ETB"));
		InvoiceView other = this.fixtures.visitInvoice(payerId, "1250.00");
		call(HttpMethod.POST, MY + "/service-credit", "/api/v1/invoices/" + other.id() + "/discounts/service-credit",
				Map.of(), customer, 422);
		call(HttpMethod.POST, MY + "/service-credit", "/api/v1/invoices/" + UuidV7.next() + "/discounts/service-credit",
				Map.of(), customer, 404);
		call(HttpMethod.GET, "/api/v1/admin/invoices/{invoiceId}/discounts",
				"/api/v1/admin/invoices/" + invoice.id() + "/discounts", null, this.invoiceViewer, 200);

		String revocation = "/api/v1/admin/service-credit-grants/" + active.get("id") + "/revocation";
		Map<String, Object> current = call(HttpMethod.GET, CREDITS, credits, null, this.creditViewer, 200).json();
		@SuppressWarnings("unchecked")
		Object lockVersion = ((List<Map<String, Object>>) current.get("grants")).stream()
			.filter(grant -> grant.get("id").equals(active.get("id")))
			.findFirst()
			.orElseThrow()
			.get("lockVersion");
		call(HttpMethod.POST, REVOCATION, revocation, Map.of("lockVersion", lockVersion, "reason", "OTHER"),
				this.creditViewer, 403);
		Map<String, Object> revoked = call(HttpMethod.POST, REVOCATION, revocation,
				Map.of("lockVersion", lockVersion, "reason", "GRANTED_IN_ERROR", "note", "Test note"), this.creditMaker, 200)
			.json();
		assertThat(revoked.get("status")).isEqualTo("REVOKED");
		call(HttpMethod.POST, REVOCATION, revocation, Map.of("lockVersion", revoked.get("lockVersion"), "reason", "OTHER"),
				this.creditMaker, 409);
		call(HttpMethod.POST, REVOCATION, "/api/v1/admin/service-credit-grants/" + UuidV7.next() + "/revocation",
				Map.of("lockVersion", 0, "reason", "OTHER"), this.creditMaker, 404);
	}

	@TestFactory
	Stream<DynamicTest> documentedExamplesMatchTheirSchemas() {
		List<DynamicTest> tests = new ArrayList<>();
		this.contract.pathItems().forEach((path, item) -> {
			if (!path.startsWith(PROMOTIONS) && !path.startsWith("/api/v1/invoices/{invoiceId}/discounts")
					&& !path.startsWith("/api/v1/admin/invoices/{invoiceId}/discounts") && !path.contains("service-credit")) {
				return;
			}
			for (String method : item.node().keySet()) {
				if (!Set.of("get", "post", "put", "patch", "delete").contains(method)
						|| OpenApiContract.isPlanned(item.child(method))) {
					continue;
				}
				for (String status : item.child(method).child("responses").node().keySet()) {
					OpenApiContract.Response response = this.contract.response(method, path, Integer.parseInt(status));
					if (!this.contract.resolve(response.node()).node().containsKey("content")) {
						continue;
					}
					for (String mediaType : response.mediaTypes()) {
						examples(response, mediaType).forEach((name, example) -> tests.add(DynamicTest.dynamicTest(
								method.toUpperCase(Locale.ROOT) + " " + path + " " + status + " " + name,
								() -> assertThat(this.contract.violations(example, response.schema(mediaType))).isEmpty())));
					}
				}
			}
		});
		assertThat(tests).hasSizeGreaterThan(10);
		return tests.stream();
	}

	// --- Helpers ---

	/** A short unique suffix: role codes are at most 64 characters. */
	private static String suffix() {
		return UuidV7.next().toString().substring(24);
	}

	private static Map<String, Object> input(String code) {
		Map<String, Object> input = new LinkedHashMap<>();
		input.put("kind", "CODE");
		input.put("names", List.of(Map.of("language", "en", "name", "Test discount")));
		input.put("code", code);
		input.put("discount", Map.of("type", "PERCENTAGE", "percent", "10"));
		input.put("eligibility",
				Map.of("firstBookingOnly", false, "serviceCodes", List.of(), "items", List.of("VISIT", "OVERTIME")));
		input.put("usageLimit", 10);
		input.put("usageLimitPerCustomer", 1);
		input.put("validUntil", NOW.plus(Duration.ofDays(30)).toString());
		return input;
	}

	private Map<String, @Nullable Object> examples(OpenApiContract.Response response, String mediaType) {
		Map<String, @Nullable Object> examples = new LinkedHashMap<>();
		if (response.example(mediaType) != null) {
			examples.put("example", response.example(mediaType));
		}
		OpenApiContract.Node content = this.contract.resolve(response.node()).child("content").child(mediaType);
		if (content.node().containsKey("examples")) {
			OpenApiContract.Node named = content.child("examples");
			for (String name : named.node().keySet()) {
				examples.put(name, this.contract.resolve(named.child(name)).node().get("value"));
			}
		}
		return examples;
	}

	/** Signs a customer in with a phone OTP, as the app does. */
	private IdentityApi.Answer signIn(String phone) {
		IdentityApi.Answer challenge = this.api.requestCode(phone, "CUSTOMER");
		String otp = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = this.api.verifyCode(challenge.string("challengeId"), otp,
				"test-device-promotions");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		return signedIn;
	}

	private IdentityApi.Answer call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String token, int status) {
		return call(method, contractPath, path, body, token, Map.of(), status);
	}

	private IdentityApi.Answer call(HttpMethod method, String contractPath, String path, @Nullable Object body,
			@Nullable String token, Map<String, String> headers, int status) {
		IdentityApi.Answer answer = this.api.exchange(method, path, body, "ET", token, headers);

		assertThat(answer.status()).as("%s %s: %s", method, path, answer.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response(method.name(), contractPath, status);
		assertThat(documented.mediaTypes()).as("%s %s media type", method, path).containsExactly(answer.contentType());
		assertThat(documented.headers()).as("%s %s headers", method, path)
			.allSatisfy(header -> assertThat(answer.headers().getFirst(header)).as(header).isNotNull());
		assertThat(this.contract.violations(answer.parsed(), documented.schema(answer.contentType())))
			.as("%s %s %s body", method, path, status)
			.isEmpty();
		return answer;
	}

}
