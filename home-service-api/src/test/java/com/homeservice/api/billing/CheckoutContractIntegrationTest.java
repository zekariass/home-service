package com.homeservice.api.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.billing.payment.PaymentProperties;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.json.JsonMapper;

/**
 * The checkout, payment-link and admin payment-link endpoints answer exactly as
 * {@code contracts/openapi/modules/billing.yaml} says: the documented status, media type and headers,
 * and a body that matches the documented schema, for each caller and each documented problem this
 * test can reach. Checkout answers are never cached, and the link's pages send no referrer.
 */
@IntegrationTest
class CheckoutContractIntegrationTest {

	static final Instant NOW = Instant.parse("2029-07-02T07:00:00Z");

	static final String CHECKOUT = "/api/v1/invoices/{invoiceId}/checkout";

	static final String START = "/api/v1/invoices/{invoiceId}/payment-attempts";

	static final String ATTEMPT = "/api/v1/payment-attempts/{attemptId}";

	static final String RETURN = "/api/v1/payment-attempts/{attemptId}/return";

	static final String LINK_CHECKOUT = "/api/v1/payment-links/checkout";

	static final String LINK_START = "/api/v1/payment-links/attempts";

	static final String LINK_STATUS = "/api/v1/payment-links/attempts/{attemptId}/status";

	static final String LINK_RETURN = "/api/v1/payment-links/attempts/{attemptId}/return";

	static final String ADMIN_LINKS = "/api/v1/admin/invoices/{invoiceId}/payment-links";

	static final String ADMIN_REVOKE = "/api/v1/admin/payment-links/{linkId}/revocation";

	static final String METHODS = "/api/v1/markets/{code}/payment-methods";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	AgreementService agreements;

	@Autowired
	InvoiceService invoices;

	@Autowired
	PaymentService payments;

	@Autowired
	FakePaymentGateway fake;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	TestClock clock;

	@Autowired
	PaymentProperties properties;

	private final OpenApiContract contract = OpenApiContract.load();

	BillingFixtures billing;

	PaymentFixtures fixtures;

	IdentityTestData identity;

	InvoiceView invoice;

	String customer;

	String otherCustomer;

	String provider;

	String linkStaff;

	String viewerOnly;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		CheckoutIntegrationTest.clearRateLimits(this.redis);
		this.billing = new BillingFixtures(this.agreements, this.jdbc);
		this.fixtures = new PaymentFixtures(this.invoices, this.payments, this.fake, this.jdbc, this.port);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		IdentityApi api = new IdentityApi(this.port);
		IdentityApi.Answer payer = signIn(api, "+251900000501", "CUSTOMER");
		this.customer = payer.string("accessToken");
		this.otherCustomer = signIn(api, "+251900000502", "CUSTOMER").string("accessToken");
		this.provider = signIn(api, "+251900000503", "PROVIDER").string("accessToken");
		AgreementView order = this.billing.oneTimeOrder(LocalDate.of(2029, 7, 12),
				UUID.fromString(payer.string("accountId")));
		this.invoice = this.fixtures.issuedInvoice(order, "1250.00");
		this.linkStaff = this.identity.staffToken(this.identity.staffUser("test-link-staff-" + UuidV7.next(),
				List.of("ET"), "billing.view-payment-links", "billing.manage-payment-links"), NOW);
		this.viewerOnly = this.identity.staffToken(this.identity.staffUser("test-link-viewer-" + UuidV7.next(),
				List.of("ET"), "billing.view-payment-links"), NOW);
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.billing.deleteCreated();
		this.identity.reset();
		this.clock.useSystemTime();
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@CsvSource({ "ET, 200", "XX, 404", "e1, 400" })
	void theMethodListMatchesTheContract(String market, int status) {
		Actual actual = exchange(HttpMethod.GET, "/api/v1/markets/" + market + "/payment-methods", null, null, null,
				Map.of());

		matches("GET", METHODS, actual, status);
	}

	@Test
	void theSignedInPayerChecksOutAsTheContractSays() {
		Actual checkout = exchange(HttpMethod.GET, "/api/v1/invoices/" + this.invoice.id() + "/checkout", null,
				this.customer, null, Map.of());
		matches("GET", CHECKOUT, checkout, 200);
		assertThat(checkout.json().get("state")).isEqualTo("PAYABLE");
		assertThat(checkout.headers().getCacheControl()).isEqualTo("no-store");

		Actual started = start(this.customer, "key-0000000000005001", "fake-card", null);
		matches("POST", START, started, 201);
		assertThat(started.headers().getCacheControl()).isEqualTo("no-store");
		String attemptId = String.valueOf(((Map<?, ?>) started.json().get("attempt")).get("id"));

		// The same request again answers with the same attempt.
		Actual replay = start(this.customer, "key-0000000000005001", "fake-card", null);
		matches("POST", START, replay, 201);
		assertThat(((Map<?, ?>) replay.json().get("attempt")).get("id")).isEqualTo(attemptId);

		Actual warning = start(this.customer, "key-0000000000005002", "fake-wallet", "+251900000599");
		matches("POST", START, warning, 409);
		assertThat(warning.json().get("type")).isEqualTo("urn:home-service:problem:earlier-payment-awaiting");

		Actual reused = start(this.customer, "key-0000000000005001", "fake-wallet", "+251900000599");
		matches("POST", START, reused, 422);

		matches("GET", ATTEMPT,
				exchange(HttpMethod.GET, "/api/v1/payment-attempts/" + attemptId, null, this.customer, null, Map.of()),
				200);
		matches("POST", RETURN, exchange(HttpMethod.POST, "/api/v1/payment-attempts/" + attemptId + "/return", null,
				this.customer, null, Map.of()), 200);
		// Another customer's attempt and invoice are unknown to them.
		matches("GET", ATTEMPT, exchange(HttpMethod.GET, "/api/v1/payment-attempts/" + attemptId, null,
				this.otherCustomer, null, Map.of()), 404);
		matches("GET", CHECKOUT, exchange(HttpMethod.GET, "/api/v1/invoices/" + this.invoice.id() + "/checkout",
				null, this.otherCustomer, null, Map.of()), 404);
	}

	@ParameterizedTest(name = "{0} {1} as {2} -> {3}")
	@CsvSource({ "GET, checkout, provider, 403", "GET, checkout, staff, 403", "GET, checkout, none, 401",
			"GET, checkout, bad-id, 400", "GET, checkout, customer-ug, 403", "POST, start, provider, 403",
			"POST, start, none, 401",
			"POST, start, bad-key, 400", "POST, start, bad-method, 422", "GET, attempt, provider, 403",
			"GET, attempt, customer, 404", "POST, return, none, 401" })
	void theSignedInPayerSeesTheDocumentedProblems(String method, String endpoint, String who, int status) {
		String invoiceId = who.equals("bad-id") ? "not-a-uuid" : this.invoice.id().toString();
		String token = switch (who) {
			case "provider" -> this.provider;
			case "staff" -> this.linkStaff;
			case "none" -> null;
			default -> this.customer;
		};
		String contractPath = switch (endpoint) {
			case "checkout" -> CHECKOUT;
			case "start" -> START;
			case "attempt" -> ATTEMPT;
			default -> RETURN;
		};
		Actual actual = switch (endpoint) {
			case "checkout" -> exchange(HttpMethod.GET, "/api/v1/invoices/" + invoiceId + "/checkout", null, token,
					who.equals("staff") ? "ET" : who.equals("customer-ug") ? "UG" : null, Map.of());
			case "start" -> exchange(HttpMethod.POST, "/api/v1/invoices/" + invoiceId + "/payment-attempts",
					attemptBody(who.equals("bad-method") ? "not-a-method" : "fake-card", null), token, null,
					Map.of("Idempotency-Key", who.equals("bad-key") ? "short" : "key-0000000000005101"));
			case "attempt" -> exchange(HttpMethod.GET, "/api/v1/payment-attempts/" + UuidV7.next(), null, token,
					null, Map.of());
			default -> exchange(HttpMethod.POST, "/api/v1/payment-attempts/" + UuidV7.next() + "/return", null, token,
					null, Map.of());
		};

		matches(method, contractPath, actual, status);
	}

	@Test
	void aPaymentLinkIsCreatedUsedAndRevokedAsTheContractSays() {
		Actual created = exchange(HttpMethod.POST, "/api/v1/admin/invoices/" + this.invoice.id() + "/payment-links",
				null, this.linkStaff, "ET", Map.of("Idempotency-Key", "key-0000000000005201"));
		matches("POST", ADMIN_LINKS, created, 201);
		String url = String.valueOf(created.json().get("url"));
		String token = url.substring(url.lastIndexOf('/') + 1);
		Map<?, ?> link = (Map<?, ?>) created.json().get("link");

		Actual opened = linkPost("/api/v1/payment-links/checkout", Map.of("token", token), Map.of());
		matches("POST", LINK_CHECKOUT, opened, 200);
		assertThat(opened.headers().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
		assertThat(opened.headers().getCacheControl()).isEqualTo("no-store");

		Map<String, Object> attempt = new LinkedHashMap<>(attemptBody("fake-card", null));
		attempt.put("token", token);
		Actual started = linkPost("/api/v1/payment-links/attempts", attempt,
				Map.of("Idempotency-Key", "key-0000000000005202"));
		matches("POST", LINK_START, started, 201);
		String attemptId = String.valueOf(((Map<?, ?>) started.json().get("attempt")).get("id"));
		matches("POST", LINK_STATUS,
				linkPost("/api/v1/payment-links/attempts/" + attemptId + "/status", Map.of("token", token), Map.of()),
				200);
		matches("POST", LINK_RETURN,
				linkPost("/api/v1/payment-links/attempts/" + attemptId + "/return", Map.of("token", token), Map.of()),
				200);

		Actual listed = exchange(HttpMethod.GET, "/api/v1/admin/invoices/" + this.invoice.id() + "/payment-links",
				null, this.viewerOnly, "ET", Map.of());
		matches("GET", ADMIN_LINKS, listed, 200);
		assertThat(listed.body()).doesNotContain(token);
		Map<?, ?> current = (Map<?, ?>) ((List<?>) listed.json().get("items")).getFirst();

		// A viewer may not revoke; a stale version is a conflict.
		matches("POST", ADMIN_REVOKE, exchange(HttpMethod.POST, "/api/v1/admin/payment-links/" + link.get("id")
				+ "/revocation", Map.of("lockVersion", current.get("lockVersion"), "reason", "REPLACED"),
				this.viewerOnly, "ET", Map.of()), 403);
		Actual revoked = exchange(HttpMethod.POST, "/api/v1/admin/payment-links/" + link.get("id") + "/revocation",
				Map.of("lockVersion", current.get("lockVersion"), "reason", "REPLACED"), this.linkStaff, "ET",
				Map.of());
		matches("POST", ADMIN_REVOKE, revoked, 200);
		assertThat(revoked.json().get("status")).isEqualTo("REVOKED");
		matches("POST", ADMIN_REVOKE, exchange(HttpMethod.POST, "/api/v1/admin/payment-links/" + link.get("id")
				+ "/revocation", Map.of("lockVersion", current.get("lockVersion"), "reason", "REPLACED"),
				this.linkStaff, "ET", Map.of()), 409);

		// A revoked link shows nothing more and starts nothing; its attempt stays readable, status only.
		matches("POST", LINK_CHECKOUT, linkPost("/api/v1/payment-links/checkout", Map.of("token", token), Map.of()),
				410);
		matches("POST", LINK_START, linkPost("/api/v1/payment-links/attempts", attempt,
				Map.of("Idempotency-Key", "key-0000000000005203")), 410);
		Actual status = linkPost("/api/v1/payment-links/attempts/" + attemptId + "/status", Map.of("token", token),
				Map.of());
		matches("POST", LINK_STATUS, status, 200);
		assertThat(((Map<?, ?>) status.json().get("attempt")).get("checkoutUrl")).isNull();
	}

	/**
	 * The manage permission never implies the view permission (contract billing.yaml): staff with
	 * only billing.manage-payment-links, or with neither, cannot list, create or revoke links.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "manage only", "neither" })
	void staffWithoutTheViewPermissionCannotListCreateOrRevokeLinks(String who) {
		String permission = who.equals("manage only") ? "billing.manage-payment-links" : "support.read-complaints";
		String token = this.identity.staffToken(
				this.identity.staffUser("test-link-" + who.replace(' ', '-') + "-" + UuidV7.next(), List.of("ET"),
						permission),
				NOW);
		Actual created = exchange(HttpMethod.POST, "/api/v1/admin/invoices/" + this.invoice.id() + "/payment-links",
				null, this.linkStaff, "ET", Map.of("Idempotency-Key", "key-0000000000005401"));
		Map<?, ?> link = (Map<?, ?>) created.json().get("link");

		matches("GET", ADMIN_LINKS, exchange(HttpMethod.GET, "/api/v1/admin/invoices/" + this.invoice.id()
				+ "/payment-links", null, token, "ET", Map.of()), 403);
		matches("POST", ADMIN_LINKS, exchange(HttpMethod.POST, "/api/v1/admin/invoices/" + this.invoice.id()
				+ "/payment-links", null, token, "ET", Map.of("Idempotency-Key", "key-0000000000005402")), 403);
		matches("POST", ADMIN_REVOKE, exchange(HttpMethod.POST, "/api/v1/admin/payment-links/" + link.get("id")
				+ "/revocation", Map.of("lockVersion", link.get("lockVersion"), "reason", "REPLACED"), token, "ET",
				Map.of()), 403);
		// Nothing was created or revoked.
		Actual listed = exchange(HttpMethod.GET, "/api/v1/admin/invoices/" + this.invoice.id() + "/payment-links",
				null, this.viewerOnly, "ET", Map.of());
		assertThat((List<?>) listed.json().get("items")).singleElement()
			.satisfies(item -> assertThat(((Map<?, ?>) item).get("status")).isEqualTo("ACTIVE"));
	}

	@Test
	void unknownMalformedAndBusyLinkRequestsGetTheDocumentedProblems() {
		matches("POST", LINK_CHECKOUT,
				linkPost("/api/v1/payment-links/checkout", Map.of("token", PaymentLinkService.newToken()), Map.of()),
				404);
		matches("POST", LINK_CHECKOUT, linkPost("/api/v1/payment-links/checkout", Map.of("token", "short"), Map.of()),
				400);
		matches("POST", LINK_STATUS, linkPost("/api/v1/payment-links/attempts/" + UuidV7.next() + "/status",
				Map.of("token", PaymentLinkService.newToken()), Map.of()), 404);
		matches("POST", ADMIN_LINKS, exchange(HttpMethod.POST, "/api/v1/admin/invoices/" + UuidV7.next()
				+ "/payment-links", null, this.linkStaff, "ET", Map.of("Idempotency-Key", "key-0000000000005301")), 404);
		matches("GET", ADMIN_LINKS, exchange(HttpMethod.GET, "/api/v1/admin/invoices/" + this.invoice.id()
				+ "/payment-links", null, this.customer, "ET", Map.of()), 403);

		// More decimals than the currency has: 400, before any lookup (an unknown token is not a 404 here).
		Map<String, Object> tooPrecise = new LinkedHashMap<>(attemptBody("fake-card", null));
		tooPrecise.put("expectedAmount", Map.of("amount", "1250.005", "currency", "ETB"));
		matches("POST", START, exchange(HttpMethod.POST, "/api/v1/invoices/" + this.invoice.id() + "/payment-attempts",
				tooPrecise, this.customer, null, Map.of("Idempotency-Key", "key-0000000000005302")), 400);
		tooPrecise.put("token", PaymentLinkService.newToken());
		matches("POST", LINK_START,
				linkPost("/api/v1/payment-links/attempts", tooPrecise, Map.of("Idempotency-Key", "key-0000000000005303")),
				400);

		CheckoutIntegrationTest.clearRateLimits(this.redis);
		Actual last = null;
		for (int i = 0; i <= this.properties.links().requestsPerMinutePerClientIp(); i++) {
			last = linkPost("/api/v1/payment-links/checkout", Map.of("token", PaymentLinkService.newToken()), Map.of());
		}
		matches("POST", LINK_CHECKOUT, last, 429);
		assertThat(last.headers().getFirst(HttpHeaders.RETRY_AFTER)).isNotBlank();
	}

	@ParameterizedTest(name = "{0} {1} {2}")
	@CsvSource({ "GET, /api/v1/markets/{code}/payment-methods, 200", "GET, " + CHECKOUT + ", 200",
			"POST, " + START + ", 201", "POST, " + START + ", 409", "GET, " + ATTEMPT + ", 200",
			"POST, " + LINK_CHECKOUT + ", 200", "POST, " + LINK_START + ", 201", "POST, " + LINK_STATUS + ", 200",
			"GET, " + ADMIN_LINKS + ", 200", "POST, " + ADMIN_LINKS + ", 201", "POST, " + ADMIN_REVOKE + ", 200" })
	void documentedExamplesMatchTheirSchemas(String method, String contractPath, int status) {
		OpenApiContract.Response documented = this.contract.response(method, contractPath, status);
		for (String mediaType : documented.mediaTypes()) {
			Object example = documented.example(mediaType);
			if (example != null) {
				assertThat(this.contract.violations(example, documented.schema(mediaType))).isEmpty();
			}
		}
	}

	private void matches(String method, String contractPath, @Nullable Actual actual, int status) {
		assertThat(actual).isNotNull();
		OpenApiContract.Response documented = this.contract.response(method, contractPath, status);
		assertThat(actual.status()).as(actual.body()).isEqualTo(status);
		assertThat(documented.mediaTypes()).contains(actual.contentType());
		assertThat(documented.headers()).allSatisfy(header -> assertThat(actual.headers().getFirst(header))
			.as("header " + header)
			.isNotNull());
		Object body = JsonMapper.shared().readValue(actual.body(), Object.class);
		assertThat(this.contract.violations(body, documented.schema(actual.contentType()))).as(actual.body()).isEmpty();
		if (contractPath.startsWith("/api/v1/payment-links/")) {
			// Every link response, problems included (contract, "PAYMENT-LINK TOKEN").
			assertThat(actual.headers().getCacheControl()).isEqualTo("no-store");
			assertThat(actual.headers().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
		}
	}

	private Actual start(String token, String key, String method, @Nullable String phone) {
		return exchange(HttpMethod.POST, "/api/v1/invoices/" + this.invoice.id() + "/payment-attempts",
				attemptBody(method, phone), token, null, Map.of("Idempotency-Key", key));
	}

	private static Map<String, Object> attemptBody(String method, @Nullable String phone) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("method", method);
		body.put("expectedAmount", Map.of("amount", "1250.00", "currency", "ETB"));
		if (phone != null) {
			body.put("phoneNumber", phone);
		}
		return body;
	}

	private Actual linkPost(String path, Object body, Map<String, String> headers) {
		return exchange(HttpMethod.POST, path, body, null, null, headers);
	}

	private IdentityApi.Answer signIn(IdentityApi api, String phone, String accountType) {
		IdentityApi.Answer challenge = api.requestCode(phone, accountType);
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = api.verifyCode(challenge.string("challengeId"), code, "test-device-checkout");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		return signedIn;
	}

	private Actual exchange(HttpMethod method, String path, @Nullable Object body, @Nullable String token,
			@Nullable String market, Map<String, String> extraHeaders) {
		RestClient.RequestBodySpec request = RestClient.create("http://localhost:" + this.port)
			.method(method)
			.uri(path)
			.headers(headers -> {
				extraHeaders.forEach(headers::set);
				if (market != null) {
					headers.set("X-Market", market);
				}
				if (token != null) {
					headers.setBearerAuth(token);
				}
			});
		if (body != null) {
			request.contentType(MediaType.APPLICATION_JSON).body(JsonMapper.shared().writeValueAsString(body));
		}
		return request.exchange((req, response) -> new Actual(response.getStatusCode().value(),
				String.valueOf(response.getHeaders().getContentType()), response.getHeaders(),
				new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
	}

	record Actual(int status, String contentType, HttpHeaders headers, String body) {

		Map<?, ?> json() {
			return JsonMapper.shared().readValue(this.body, Map.class);
		}

	}

}
