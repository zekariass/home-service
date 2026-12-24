package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.PaymentFixtures.MARKET;
import static com.homeservice.api.billing.PaymentFixtures.WALLET;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.client.RestClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.OpenApiContract;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.json.JsonMapper;

/**
 * The payment webhook endpoint answers exactly as {@code contracts/openapi/modules/billing.yaml} says
 * (status, media type, headers and problem body), without an access token, and stores only genuine,
 * fresh webhooks, with the payer's personal data masked. The documented example matches its schema.
 */
@IntegrationTest
class PaymentWebhookContractIntegrationTest {

	static final Instant NOW = Instant.parse("2029-05-07T07:00:00Z");

	static final String CONTRACT_PATH = "/api/v1/payments/webhooks/{gateway}/{marketCode}";

	@LocalServerPort
	int port;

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
	TestClock clock;

	private final OpenApiContract contract = OpenApiContract.load();

	BillingFixtures billing;

	PaymentFixtures fixtures;

	PaymentAttemptView attempt;

	@BeforeEach
	void setUp() {
		this.clock.fixAt(NOW);
		this.billing = new BillingFixtures(this.agreements, this.jdbc);
		this.fixtures = new PaymentFixtures(this.invoices, this.payments, this.fake, this.jdbc, this.port);
		InvoiceView invoice = this.fixtures.issuedInvoice(this.billing.oneTimeOrder(LocalDate.of(2029, 5, 20), PAYER),
				"1250.00");
		this.attempt = this.fixtures.start(this.fixtures.intent(invoice.id()).id(), WALLET, "contract");
	}

	@AfterEach
	void tearDown() {
		this.fixtures.deleteCreated();
		this.billing.deleteCreated();
		this.clock.useSystemTime();
	}

	@ParameterizedTest(name = "{0} -> {2}")
	@CsvSource({ "genuine, ET, 204", "redelivered, ET, 204", "unsigned, ET, 401", "wrong-signature, ET, 401",
			"stale, ET, 401", "not-json, ET, 400", "genuine, ZZ, 404", "genuine, UG, 404", "genuine, et, 404",
			"other-gateway, ET, 404", "bearer-header, ET, 204" })
	void responsesMatchTheContract(String request, String market, int status) {
		String eventId = "evt_contract_" + UuidV7.next();
		String body = request.equals("not-json") ? "not json"
				: this.fake.webhookBody(eventId, "payment.succeeded", this.attempt.id());
		Instant signedAt = request.equals("stale") ? NOW.minusSeconds(3600) : NOW;
		Map<String, String> headers = new HashMap<>(this.fake.webhook(MARKET, body, signedAt).headers());
		switch (request) {
			case "unsigned" -> headers.clear();
			case "wrong-signature" -> headers.put(FakePaymentGateway.SIGNATURE_HEADER,
					"t=" + NOW.getEpochSecond() + ",v1=" + "0".repeat(64));
			// A gateway's own Authorization header is not taken for an access token.
			case "bearer-header" -> headers.put(HttpHeaders.AUTHORIZATION, "Bearer not-one-of-ours");
			default -> {
			}
		}
		String gateway = request.equals("other-gateway") ? "chapa" : "fake";
		String path = "/api/v1/payments/webhooks/" + gateway + "/" + market;
		if (request.equals("redelivered")) {
			post(path, headers, body);
		}

		Actual actual = post(path, headers, body);

		assertThat(actual.status()).as(actual.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response("POST", CONTRACT_PATH, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(actual.headers().getFirst(header)).isNotNull());
		if (status == 204) {
			assertThat(actual.body()).isEmpty();
			assertThat(this.fixtures.storedWebhooks(eventId)).isEqualTo(1);
		}
		else {
			assertThat(documented.mediaTypes()).containsExactly(actual.contentType());
			Object problem = JsonMapper.shared().readValue(actual.body(), Object.class);
			assertThat(this.contract.violations(problem, documented.schema(actual.contentType()))).isEmpty();
			assertThat(this.fixtures.storedWebhooks(eventId)).isZero();
		}
	}

	@Test
	void theStoredWebhookHasThePayersPersonalDataMasked() {
		String eventId = "evt_redact_" + UuidV7.next();
		assertThat(this.fixtures.postWebhook(eventId, "payment.pending", this.attempt.id(), NOW)).isEqualTo(204);

		String stored = this.fixtures.storedPayload(eventId);
		assertThat(stored).doesNotContain("+251900000000").doesNotContain("Test Payer").contains("[redacted]");
		assertThat(stored).contains(this.attempt.id().toString());
	}

	@Test
	void theDocumentedRequestExampleMatchesItsSchema() {
		OpenApiContract.Node body = this.contract.at(
				"./modules/billing.yaml#/paths/~1api~1v1~1payments~1webhooks~1%7Bgateway%7D~1%7BmarketCode%7D/post/requestBody/content/application~1json");
		assertThat(this.contract.violations(body.node().get("example"),
				this.contract.at("./modules/billing.yaml#/components/schemas/GatewayWebhookEvent")))
			.isEmpty();
	}

	private Actual post(String path, Map<String, String> headers, String body) {
		return RestClient.create("http://localhost:" + this.port)
			.post()
			.uri(path)
			.contentType(MediaType.APPLICATION_JSON)
			.headers(httpHeaders -> headers.forEach(httpHeaders::set))
			.body(body.getBytes(StandardCharsets.UTF_8))
			.exchange((request, response) -> new Actual(response.getStatusCode().value(),
					String.valueOf(response.getHeaders().getContentType()), response.getHeaders(),
					new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
	}

	record Actual(int status, String contentType, HttpHeaders headers, String body) {
	}

}
