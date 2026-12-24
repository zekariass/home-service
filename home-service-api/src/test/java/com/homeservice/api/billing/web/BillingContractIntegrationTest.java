package com.homeservice.api.billing.web;

import static com.homeservice.api.billing.BillingFixtures.GATEWAY;
import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.STAFF;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.BillingFixtures.inUganda;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.billing.BillingFixtures;
import com.homeservice.api.billing.BillingService;
import com.homeservice.api.billing.CreditNoteReason;
import com.homeservice.api.billing.InvoiceService;
import com.homeservice.api.billing.InvoiceView;
import com.homeservice.api.billing.PaymentToAllocate;
import com.homeservice.api.identity.IdentityApi;
import com.homeservice.api.identity.IdentityTestData;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.json.JsonMapper;

/**
 * The invoice endpoints answer exactly as {@code contracts/openapi/modules/billing.yaml} says: the
 * documented status, media type and headers, and a body that matches the documented schema (no
 * missing and no undocumented fields), for staff with and without the permission. The documented
 * examples match their schemas too.
 */
@IntegrationTest
class BillingContractIntegrationTest {

	static final Instant NOW = Instant.parse("2029-03-05T06:00:00Z");

	static final String ONE = "/api/v1/admin/invoices/{invoiceId}";

	static final String LIST = "/api/v1/admin/invoices";

	@LocalServerPort
	int port;

	@Autowired
	ApplicationContext context;

	@Autowired
	AgreementService agreements;

	@Autowired
	BillingService billing;

	@Autowired
	InvoiceService invoices;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	TestClock clock;

	private final OpenApiContract contract = OpenApiContract.load();

	BillingFixtures fixtures;

	IdentityTestData identity;

	AgreementView order;

	InvoiceView invoice;

	String viewer;

	String otherStaff;

	String customer;

	String provider;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.fixtures = new BillingFixtures(this.agreements, this.jdbc);
		this.identity = IdentityTestData.from(this.context);
		this.identity.reset();
		this.order = this.fixtures.oneTimeOrder(LocalDate.of(2029, 3, 13), PAYER);
		inEthiopia(() -> this.billing.startBilling(this.order.id(), "customer-app"));
		this.invoice = inEthiopia(() -> this.invoices.findByAgreement(this.order.id())).getFirst();
		inEthiopia(() -> this.invoices.issueCreditNote(this.invoice.id(), CreditNoteReason.GOODWILL,
				Money.of("250.00", "ETB"), STAFF, "admin-console"));
		inEthiopia(() -> this.invoices.allocatePayment(
				PaymentToAllocate.toOne(UuidV7.next(), this.invoice.id(), Money.of("400.00", "ETB")), GATEWAY,
				"fake-gateway"));
		this.viewer = token(staff("billing-viewer", "billing.view-invoices"));
		this.otherStaff = token(staff("billing-other", "support.read-complaints"));
		IdentityApi api = new IdentityApi(this.port);
		this.customer = signIn(api, "+251900000201", "CUSTOMER");
		this.provider = signIn(api, "+251900000202", "PROVIDER");
	}

	@AfterEach
	void tearDown() {
		this.identity.reset();
		this.fixtures.deleteCreated();
		this.clock.useSystemTime();
	}

	@ParameterizedTest(name = "{0} as {1} in {2} -> {4}")
	@CsvSource({ "one, viewer, ET, invoice, 200", "one, viewer, ET, unknown, 404", "one, viewer, ET, not-a-uuid, 400",
			"one, viewer, , invoice, 400", "one, other, ET, invoice, 403", "one, viewer, UG, invoice, 403",
			"one, none, ET, invoice, 401", "list, viewer, ET, agreement, 200", "list, viewer, ET, unknown, 200",
			"list, viewer, ET, not-a-uuid, 400", "list, viewer, , agreement, 400", "list, other, ET, agreement, 403",
			"list, none, ET, agreement, 401", "one, customer, ET, invoice, 403", "one, provider, ET, invoice, 403",
			"list, customer, ET, agreement, 403", "list, provider, ET, agreement, 403" })
	void responsesMatchTheContract(String endpoint, String who, @Nullable String market, String id, int status) {
		String contractPath = endpoint.equals("one") ? ONE : LIST;
		String value = switch (id) {
			case "invoice" -> this.invoice.id().toString();
			case "agreement" -> this.order.id().toString();
			case "unknown" -> UuidV7.next().toString();
			default -> id;
		};
		String path = endpoint.equals("one") ? "/api/v1/admin/invoices/" + value : "/api/v1/admin/invoices?agreementId=" + value;
		String token = switch (who) {
			case "viewer" -> this.viewer;
			case "other" -> this.otherStaff;
			case "customer" -> this.customer;
			case "provider" -> this.provider;
			default -> null;
		};
		OpenApiContract.Response documented = this.contract.response("GET", contractPath, status);

		Actual actual = get(path, market, token);

		assertThat(actual.status()).as(actual.body()).isEqualTo(status);
		assertThat(documented.mediaTypes()).containsExactly(actual.contentType());
		assertThat(documented.headers()).allSatisfy(header -> assertThat(actual.headers().getFirst(header)).isNotNull());
		Object body = JsonMapper.shared().readValue(actual.body(), Object.class);
		assertThat(this.contract.violations(body, documented.schema(actual.contentType()))).isEmpty();
	}

	@Test
	void anInvoiceIsShownWithItsLinesCreditNotesAndPaymentsAsDecimalStrings() {
		Actual actual = get("/api/v1/admin/invoices/" + this.invoice.id(), "ET", this.viewer);

		assertThat(actual.status()).isEqualTo(200);
		Map<?, ?> body = JsonMapper.shared().readValue(actual.body(), Map.class);
		assertThat(body.get("status")).isEqualTo("PARTLY_PAID");
		assertThat(body.get("kind")).isEqualTo("PERIOD");
		assertThat(body.get("number")).isEqualTo(this.invoice.number());
		assertThat(body.get("issuedAt")).isEqualTo(NOW.toString());
		assertThat(body.get("total")).isEqualTo(Map.of("amount", "1250.00", "currency", "ETB"));
		assertThat(body.get("credited")).isEqualTo(Map.of("amount", "250.00", "currency", "ETB"));
		assertThat(body.get("paid")).isEqualTo(Map.of("amount", "400.00", "currency", "ETB"));
		assertThat(body.get("balance")).isEqualTo(Map.of("amount", "600.00", "currency", "ETB"));
		assertThat((List<?>) body.get("lines")).hasSize(1);
		assertThat((List<?>) body.get("creditNotes")).singleElement()
			.satisfies(note -> assertThat(((Map<?, ?>) note).get("reason")).isEqualTo("GOODWILL"));
		assertThat((List<?>) body.get("payments")).hasSize(1);
	}

	/** UGX has no decimals: its amounts are whole numbers in the response (Design §15.11). */
	@Test
	void aUgandanInvoiceShowsWholeShillings() {
		AgreementView ugandan = this.fixtures.oneTimeOrderInUganda(LocalDate.of(2029, 3, 14));
		inUganda(() -> this.billing.startBilling(ugandan.id(), "customer-app"));
		InvoiceView invoice = inUganda(() -> this.invoices.findByAgreement(ugandan.id())).getFirst();
		String ugandaViewer = token(this.identity.staffUser("test-billing-viewer-ug-" + UuidV7.next(), List.of("UG"),
				"billing.view-invoices"));

		Actual actual = get("/api/v1/admin/invoices/" + invoice.id(), "UG", ugandaViewer);

		assertThat(actual.status()).isEqualTo(200);
		Map<?, ?> body = JsonMapper.shared().readValue(actual.body(), Map.class);
		assertThat(body.get("total")).isEqualTo(Map.of("amount", "85000", "currency", "UGX"));
		assertThat(body.get("balance")).isEqualTo(Map.of("amount", "85000", "currency", "UGX"));
		assertThat(this.contract.violations(JsonMapper.shared().readValue(actual.body(), Object.class),
				this.contract.response("GET", ONE, 200).schema(actual.contentType()))).isEmpty();
	}

	@ParameterizedTest(name = "{0} {1}")
	@CsvSource({ "/api/v1/admin/invoices, 200", "/api/v1/admin/invoices/{invoiceId}, 200" })
	void documentedExamplesMatchTheirSchemas(String contractPath, int status) {
		OpenApiContract.Response documented = this.contract.response("GET", contractPath, status);
		String mediaType = documented.mediaTypes().iterator().next();

		assertThat(documented.example(mediaType)).isNotNull();
		assertThat(this.contract.violations(documented.example(mediaType), documented.schema(mediaType))).isEmpty();
	}

	private UUID staff(String name, String permission) {
		return this.identity.staffUser("test-" + name + "-" + UuidV7.next(), List.of("ET"), permission);
	}

	private String signIn(IdentityApi api, String phone, String accountType) {
		IdentityApi.Answer challenge = api.requestCode(phone, accountType);
		String code = this.identity.sms().codeFor(UUID.fromString(challenge.string("challengeId"))).orElseThrow();
		IdentityApi.Answer signedIn = api.verifyCode(challenge.string("challengeId"), code, "test-device-billing");
		assertThat(signedIn.status()).as(signedIn.body()).isEqualTo(200);
		return signedIn.string("accessToken");
	}

	private String token(UUID staffUserId) {
		return this.identity.staffToken(staffUserId, NOW);
	}

	private Actual get(String path, @Nullable String market, @Nullable String token) {
		return RestClient.create("http://localhost:" + this.port)
			.get()
			.uri(path)
			.headers(headers -> {
				if (market != null) {
					headers.set("X-Market", market);
				}
				if (token != null) {
					headers.setBearerAuth(token);
				}
			})
			.exchange((request, response) -> new Actual(response.getStatusCode().value(),
					String.valueOf(response.getHeaders().getContentType()), response.getHeaders(),
					new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
	}

	record Actual(int status, String contentType, HttpHeaders headers, String body) {
	}

}
