package com.homeservice.api.billing;

import static com.homeservice.api.billing.BillingFixtures.PAYER;
import static com.homeservice.api.billing.BillingFixtures.inEthiopia;
import static com.homeservice.api.billing.PaymentFixtures.MARKET;
import static com.homeservice.api.billing.PaymentFixtures.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.billing.payment.gateway.fake.FakePaymentGateway;
import com.homeservice.api.scheduling.agreement.AgreementService;
import com.homeservice.api.scheduling.agreement.AgreementView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.time.TestClock;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plan P0.28: "Every recorded scenario replays in CI with the correct final state." Design §15.11:
 * a library of recorded webhook payloads (success, failure, duplicate, out of order, late),
 * replayed here through the real webhook endpoint, inbox, handler and verify listener.
 * <p>
 * The scenarios are the files in {@code src/test/resources/payments/scenarios}. Each starts with an
 * issued invoice of ETB 1250.00 (illustrative), a payment intent for it and one pending attempt with
 * the fake gateway, then runs its {@code steps} in order:
 * <ul>
 * <li>{@code {"gateway": "complete" | "fail"}}: the fake gateway's payment succeeds or fails, which
 * is what a server-side verify call reports from then on;</li>
 * <li>{@code {"webhook": {...}, "expectHttp": 204}}: posts the recorded payload, signed by the fake
 * gateway, and checks the status; {@code "signedAgo": "PT10M"} signs it that long ago, and
 * {@code "forge": true} changes the body after signing;</li>
 * <li>{@code {"advanceClock": "PT25H"}}: moves the test clock on;</li>
 * <li>{@code {"awaitIntent": "EXPIRED"}}: waits until the intent has this status;</li>
 * <li>{@code {"expectState": {...}}}: waits until every step so far is processed, then checks the
 * state as {@code expected} does, but only what it names (for example nothing paid yet).</li>
 * </ul>
 * Payload placeholders: {@code ${run}} (unique per replay, so event IDs never collide),
 * {@code ${attemptId}}, {@code ${transactionId}}, {@code ${amount}}, {@code ${otherReference}} (an
 * attempt ID no market has) and {@code ${now}}. {@code expected} is the state once every webhook is
 * processed: the attempt's, intent's and invoice's statuses, the payment's ledger postings and
 * invoice allocations, and how many webhooks the inbox stored.
 */
@IntegrationTest
class WebhookScenarioReplayIntegrationTest {

	static final Instant START = Instant.parse("2029-03-05T07:00:00Z");

	static final String AMOUNT = "1250.00";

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

	@TestFactory
	Stream<DynamicTest> everyRecordedScenarioEndsInTheCorrectState() throws IOException {
		Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath:payments/scenarios/*.json");
		assertThat(files).extracting(Resource::getFilename)
			.contains("success.json", "failure.json", "duplicate.json", "out-of-order.json", "late.json",
					"claimed-success-while-pending.json");
		return Arrays.stream(files)
			.sorted(Comparator.comparing(Resource::getFilename))
			.map(file -> DynamicTest.dynamicTest(String.valueOf(file.getFilename()), () -> replay(read(file))));
	}

	private void replay(JsonNode scenario) {
		this.clock.fixAt(START);
		BillingFixtures billing = new BillingFixtures(this.agreements, this.jdbc);
		PaymentFixtures fixtures = new PaymentFixtures(this.invoices, this.payments, this.fake, this.jdbc, this.port);
		String run = UuidV7.next().toString();
		try {
			AgreementView order = billing.oneTimeOrder(LocalDate.of(2029, 3, 20), PAYER);
			InvoiceView invoice = fixtures.issuedInvoice(order, AMOUNT);
			PaymentIntentView intent = fixtures.intent(invoice.id());
			PaymentAttemptView attempt = fixtures.start(intent.id(), WALLET, "scenario-" + run);
			Map<String, String> values = Map.of("${run}", run, "${attemptId}", attempt.id().toString(),
					"${transactionId}", String.valueOf(attempt.gatewayTransactionId()), "${amount}", AMOUNT,
					"${otherReference}", UuidV7.next().toString());

			for (JsonNode step : scenario.path("steps")) {
				if (step.has("expectState")) {
					fixtures.awaitQuiet();
					assertState(scenario.path("name").asString() + ": after step " + step, step.path("expectState"), run,
							attempt, intent, invoice, fixtures);
				}
				else {
					runStep(step, values, attempt, intent, fixtures);
				}
			}
			fixtures.awaitQuiet();

			assertState(scenario.path("name").asString() + ": end", scenario.path("expected"), run, attempt, intent,
					invoice, fixtures);
		}
		finally {
			fixtures.deleteCreated();
			billing.deleteCreated();
			this.clock.useSystemTime();
		}
	}

	private void runStep(JsonNode step, Map<String, String> values, PaymentAttemptView attempt,
			PaymentIntentView intent, PaymentFixtures fixtures) {
		if (step.has("gateway")) {
			switch (step.path("gateway").asString()) {
				case "complete" -> this.fake.complete(attempt.id());
				case "fail" -> this.fake.fail(attempt.id());
				default -> throw new IllegalArgumentException("Unknown gateway step " + step);
			}
		}
		else if (step.has("webhook")) {
			Instant now = this.clock.instant();
			String body = substitute(JsonMapper.shared().writeValueAsString(step.path("webhook")), values, now);
			Instant signedAt = step.has("signedAgo") ? now.minus(Duration.parse(step.path("signedAgo").asString()))
					: now;
			FakePaymentGateway.SignedWebhook signed = this.fake.webhook(MARKET, body, signedAt);
			String sent = step.path("forge").asBoolean(false) ? body.replace(AMOUNT, "1.00") : body;
			int status = fixtures.post("/api/v1/payments/webhooks/fake/" + MARKET, signed.headers(), sent);
			assertThat(status).as("HTTP status of " + step).isEqualTo(step.path("expectHttp").asInt());
			// One webhook at a time, as recorded: the next one is processed after this one.
			fixtures.awaitQuiet();
		}
		else if (step.has("advanceClock")) {
			this.clock.advance(Duration.parse(step.path("advanceClock").asString()));
		}
		else if (step.has("awaitIntent")) {
			String status = step.path("awaitIntent").asString();
			await().atMost(PaymentFixtures.TIMEOUT)
				.until(() -> fixtures.intentNow(intent.id()).status().name().equals(status));
		}
		else {
			throw new IllegalArgumentException("Unknown step " + step);
		}
	}

	/** Checks the state each field of {@code expected} names; a field left out is not checked. */
	private void assertState(String as, JsonNode expected, String run, PaymentAttemptView attempt,
			PaymentIntentView intent, InvoiceView invoice, PaymentFixtures fixtures) {
		if (expected.has("attempt")) {
			assertThat(fixtures.attemptNow(attempt.id()).status().name()).as(as + ": attempt")
				.isEqualTo(expected.path("attempt").asString());
		}
		if (expected.has("intent")) {
			assertThat(fixtures.intentNow(intent.id()).status().name()).as(as + ": intent")
				.isEqualTo(expected.path("intent").asString());
		}
		if (expected.has("invoice")) {
			assertThat(fixtures.invoiceNow(invoice.id()).status().name()).as(as + ": invoice")
				.isEqualTo(expected.path("invoice").asString());
		}
		if (expected.has("ledgerPostings")) {
			assertThat(fixtures.ledgerPostings(attempt.id())).as(as + ": ledger postings")
				.hasSize(expected.path("ledgerPostings").asInt());
		}
		if (expected.has("allocations")) {
			assertThat(inEthiopia(() -> this.invoices.allocations(invoice.id()))).as(as + ": allocations")
				.hasSize(expected.path("allocations").asInt());
		}
		if (expected.has("storedWebhooks")) {
			assertThat(storedWebhooks(run)).as(as + ": stored webhooks")
				.isEqualTo(expected.path("storedWebhooks").asLong());
		}
	}

	private static String substitute(String body, Map<String, String> values, Instant now) {
		String result = body.replace("${now}", now.toString());
		for (Map.Entry<String, String> value : values.entrySet()) {
			result = result.replace(value.getKey(), value.getValue());
		}
		return result;
	}

	private long storedWebhooks(String run) {
		return this.jdbc
			.sql("SELECT count(*) FROM shared_webhook_inbox WHERE source = 'fake' AND external_event_id LIKE :prefix")
			.param("prefix", "evt\\_" + run + "\\_%")
			.query(Long.class)
			.single();
	}

	private static JsonNode read(Resource file) {
		try (InputStream in = file.getInputStream()) {
			return JsonMapper.shared().readTree(in);
		}
		catch (IOException ex) {
			throw new IllegalStateException("Cannot read scenario " + file.getFilename(), ex);
		}
	}

}
