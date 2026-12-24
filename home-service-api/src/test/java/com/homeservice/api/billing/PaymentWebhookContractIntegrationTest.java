package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.PaymentFixtures.MARKET;
import static com.homeservice.api.billing.PaymentFixtures.WALLET;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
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

	/** {@code home-service.payments.webhook-max-size} in the test configuration (illustrative). */
	static final int MAX_SIZE = 64 * 1024;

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
			"stale, ET, 401", "not-json, ET, 400", "genuine, ZZ, 404", "genuine, UG, 401", "genuine, et, 404",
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
			assertDocumentedProblem(actual, status);
			assertThat(this.fixtures.storedWebhooks(eventId)).isZero();
		}
	}

	// --- Size, media type and conflicts (S1 and nit 3 of the P0.28 security review) ---

	@Test
	void aBodyOverTheMaximumSizeIsRefusedWithoutBeingStored() {
		String eventId = "evt_large_" + UuidV7.next();
		String body = padded(this.fake.webhookBody(eventId, "payment.succeeded", this.attempt.id()), MAX_SIZE + 1);
		Map<String, String> headers = this.fake.webhook(MARKET, body, NOW).headers();

		Actual declared = post("/api/v1/payments/webhooks/fake/ET", headers, body);
		Actual chunked = postChunked("/api/v1/payments/webhooks/fake/ET", headers, body);

		assertDocumentedProblem(declared, 413);
		assertDocumentedProblem(chunked, 413);
		assertThat(this.fixtures.storedWebhooks(eventId)).isZero();
	}

	@Test
	void aBodyOfExactlyTheMaximumSizeIsAccepted() {
		String eventId = "evt_max_" + UuidV7.next();
		String body = padded(this.fake.webhookBody(eventId, "payment.pending", this.attempt.id()), MAX_SIZE);

		Actual actual = post("/api/v1/payments/webhooks/fake/ET", this.fake.webhook(MARKET, body, NOW).headers(), body);

		assertThat(actual.status()).as(actual.body()).isEqualTo(204);
		assertThat(this.fixtures.storedWebhooks(eventId)).isEqualTo(1);
	}

	@Test
	void anUnknownEndpointIsAnswered404BeforeTheBodyIsConsidered() {
		String body = padded("{\"id\":\"evt_unknown\"}", MAX_SIZE + 1);

		assertThat(post("/api/v1/payments/webhooks/fake/ZZ", Map.of(), body).status()).isEqualTo(404);
		assertThat(post("/api/v1/payments/webhooks/chapa/ET", Map.of(), body).status()).isEqualTo(404);
	}

	@Test
	void aBodyThatIsNotJsonByItsMediaTypeIsRefused() {
		String eventId = "evt_text_" + UuidV7.next();
		String body = this.fake.webhookBody(eventId, "payment.succeeded", this.attempt.id());

		Actual actual = post("/api/v1/payments/webhooks/fake/ET", this.fake.webhook(MARKET, body, NOW).headers(), body,
				MediaType.TEXT_PLAIN);

		assertDocumentedProblem(actual, 415);
		assertThat(this.fixtures.storedWebhooks(eventId)).isZero();
	}

	@Test
	void anEventIdAlreadyStoredForAnotherMarketIsAConflict() {
		String eventId = "evt_conflict_" + UuidV7.next();
		String body = this.fake.webhookBody(eventId, "payment.pending", this.attempt.id());
		assertThat(post("/api/v1/payments/webhooks/fake/ET", this.fake.webhook(MARKET, body, NOW).headers(), body)
			.status()).isEqualTo(204);

		Actual actual = post("/api/v1/payments/webhooks/fake/UG", this.fake.webhook("UG", body, NOW).headers(), body);

		assertDocumentedProblem(actual, 409);
		assertThat(actual.body()).doesNotContain(BillingFixtures.ETHIOPIA.toString());
		assertThat(this.fixtures.storedWebhooks(eventId)).isEqualTo(1);
	}

	@Test
	void onlyTheWebhookEndpointItselfIsPublic() {
		String body = this.fake.webhookBody("evt_path_" + UuidV7.next(), "payment.pending", this.attempt.id());
		Map<String, String> headers = this.fake.webhook(MARKET, body, NOW).headers();

		assertThat(post("/api/v1/payments/webhooks/fake/ET/extra", headers, body).status()).isEqualTo(401);
		assertThat(post("/api/v1/payments/webhooks/fake", headers, body).status()).isEqualTo(401);
		assertThat(post("/api/v1/payments/intents", headers, body).status()).isEqualTo(401);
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
				this.contract.at("../billing/fake-gateway-webhook-event.schema.json#")))
			.isEmpty();
	}

	private void assertDocumentedProblem(Actual actual, int status) {
		assertThat(actual.status()).as(actual.body()).isEqualTo(status);
		OpenApiContract.Response documented = this.contract.response("POST", CONTRACT_PATH, status);
		assertThat(documented.headers()).allSatisfy(header -> assertThat(actual.headers().getFirst(header)).isNotNull());
		assertThat(documented.mediaTypes()).containsExactly(actual.contentType());
		Object problem = JsonMapper.shared().readValue(actual.body(), Object.class);
		assertThat(this.contract.violations(problem, documented.schema(actual.contentType()))).isEmpty();
	}

	/** The JSON body followed by spaces (still the same JSON), {@code size} bytes long. */
	private static String padded(String json, int size) {
		return json + " ".repeat(size - json.getBytes(StandardCharsets.UTF_8).length);
	}

	/** Posts with no {@code Content-Length}: the body is sent in chunks. */
	private Actual postChunked(String path, Map<String, String> headers, String body) {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + this.port + path))
			.version(HttpClient.Version.HTTP_1_1)
			.header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
			.POST(HttpRequest.BodyPublishers
				.ofInputStream(() -> new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))));
		headers.forEach(request::header);
		try (HttpClient client = HttpClient.newHttpClient()) {
			HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
			HttpHeaders responseHeaders = new HttpHeaders();
			response.headers().map().forEach(responseHeaders::addAll);
			return new Actual(response.statusCode(), String.valueOf(responseHeaders.getContentType()), responseHeaders,
					response.body());
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(ex);
		}
	}

	private Actual post(String path, Map<String, String> headers, String body) {
		return post(path, headers, body, MediaType.APPLICATION_JSON);
	}

	private Actual post(String path, Map<String, String> headers, String body, MediaType contentType) {
		return RestClient.create("http://localhost:" + this.port)
			.post()
			.uri(path)
			.contentType(contentType)
			.headers(httpHeaders -> headers.forEach(httpHeaders::set))
			.body(body.getBytes(StandardCharsets.UTF_8))
			.exchange((request, response) -> new Actual(response.getStatusCode().value(),
					String.valueOf(response.getHeaders().getContentType()), response.getHeaders(),
					new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
	}

	record Actual(int status, String contentType, HttpHeaders headers, String body) {
	}

}
