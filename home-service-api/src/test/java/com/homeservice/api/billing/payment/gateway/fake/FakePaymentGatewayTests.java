package com.homeservice.api.billing.payment.gateway.fake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.billing.payment.gateway.GatewayException;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentLookup;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentRequest;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentStatus;
import com.homeservice.api.billing.payment.gateway.GatewayRefundRequest;
import com.homeservice.api.billing.payment.gateway.GatewayOperationNotSupportedException;
import com.homeservice.api.billing.payment.gateway.MalformedWebhookException;
import com.homeservice.api.billing.payment.gateway.WebhookRejectedException;
import com.homeservice.api.billing.payment.gateway.WebhookRequest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;

/** The fake gateway behaves like a real one where the payment core relies on it. */
class FakePaymentGatewayTests {

	static final Instant NOW = Instant.parse("2029-01-01T10:00:00Z");

	static final Duration TOLERANCE = Duration.ofMinutes(5);

	final FakePaymentGateway fake = new FakePaymentGateway(Clock.fixed(NOW, ZoneOffset.UTC));

	@Test
	void creatingAPaymentIsIdempotentPerKeyAndVerifyReportsItsState() {
		UUID reference = UuidV7.next();
		GatewayPaymentRequest request = request(reference, "100.00");

		String first = this.fake.createPayment(request).gatewayTransactionId();
		String second = this.fake.createPayment(request).gatewayTransactionId();

		assertThat(second).isEqualTo(first);
		assertThat(this.fake.payment(reference)).hasValueSatisfying(payment -> {
			assertThat(payment.creationRequests()).isEqualTo(2);
			assertThat(payment.status()).isEqualTo(GatewayPaymentStatus.PENDING);
		});
		assertThatThrownBy(() -> this.fake.createPayment(request(reference, "200.00")))
			.isInstanceOfSatisfying(GatewayException.class, failure -> assertThat(failure.definitive()).isTrue());

		this.fake.complete(reference);
		assertThat(this.fake.verify(new GatewayPaymentLookup("ET", reference, null)).status())
			.isEqualTo(GatewayPaymentStatus.SUCCEEDED);
		assertThat(this.fake.verify(new GatewayPaymentLookup("ET", UuidV7.next(), null)).status())
			.isEqualTo(GatewayPaymentStatus.NOT_FOUND);
	}

	@Test
	void aSignedFreshWebhookIsAcceptedAndItsEventIdRead() {
		String body = "{\"id\":\"evt_1\",\"type\":\"payment.succeeded\",\"data\":{\"reference\":\"x\"}}";
		FakePaymentGateway.SignedWebhook signed = this.fake.webhook("ET", body, NOW.minusSeconds(60));

		assertThat(this.fake.verifyWebhook(request("ET", signed.headers(), body)).externalEventId()).isEqualTo("evt_1");
	}

	@Test
	void aWebhookIsRejectedWithoutAValidSignatureOrOutsideTheTolerance() {
		String body = "{\"id\":\"evt_1\"}";
		Map<String, String> signed = this.fake.webhook("ET", body, NOW).headers();

		assertThatThrownBy(() -> this.fake.verifyWebhook(request("ET", Map.of(), body)))
			.isInstanceOf(WebhookRejectedException.class);
		assertThatThrownBy(() -> this.fake.verifyWebhook(request("ET", signed, "{\"id\":\"evt_2\"}")))
			.isInstanceOf(WebhookRejectedException.class);
		// Another market's secret does not verify it.
		assertThatThrownBy(() -> this.fake.verifyWebhook(request("UG", signed, body)))
			.isInstanceOf(WebhookRejectedException.class);
		for (Instant signedAt : new Instant[] { NOW.minus(TOLERANCE).minusSeconds(1), NOW.plus(TOLERANCE).plusSeconds(1) }) {
			Map<String, String> stale = this.fake.webhook("ET", body, signedAt).headers();
			assertThatThrownBy(() -> this.fake.verifyWebhook(request("ET", stale, body)))
				.isInstanceOf(WebhookRejectedException.class)
				.hasMessageContaining("tolerance");
		}
		Map<String, String> noId = this.fake.webhook("ET", "{}", NOW).headers();
		assertThatThrownBy(() -> this.fake.verifyWebhook(request("ET", noId, "{}")))
			.isInstanceOf(MalformedWebhookException.class);
	}

	@Test
	void redactionMasksThePayerAndKeepsWhatProcessingNeeds() {
		UUID reference = UuidV7.next();
		this.fake.createPayment(request(reference, "100.00"));
		String body = this.fake.webhookBody("evt_9", "payment.succeeded", reference);

		String redacted = this.fake.redactWebhookPayload(body);

		assertThat(redacted).doesNotContain("Test Payer").doesNotContain("+251900000000");
		assertThat(this.fake.parseWebhook(redacted).merchantReference()).isEqualTo(reference);
		assertThat(this.fake.parseWebhook(redacted).externalEventId()).isEqualTo("evt_9");
		assertThat(this.fake.redactWebhookPayload("not json")).isEqualTo("{}");
	}

	@Test
	void redactionKeepsNumericAmountsExactly() {
		String body = """
				{"id":"evt_10","data":{"amount":1250.10,"fee":12345678901234567.89,\
				"payer":{"name":"Test Payer","phone":"+251900000000"}}}""";

		String redacted = this.fake.redactWebhookPayload(body);

		assertThat(redacted).contains("\"amount\":1250.10").contains("\"fee\":12345678901234567.89")
			.doesNotContain("Test Payer");
	}

	@Test
	void verifyNamesThePaymentItIsAbout() {
		UUID reference = UuidV7.next();
		this.fake.createPayment(request(reference, "100.00"));

		assertThat(this.fake.verify(new GatewayPaymentLookup("ET", reference, null)).merchantReference())
			.isEqualTo(reference);
	}

	@Test
	void refundsAreAnInterfaceHookTheFakeDoesNotSupport() {
		assertThat(this.fake.supportsRefunds()).isFalse();
		assertThatThrownBy(() -> this.fake.refund(
				new GatewayRefundRequest("ET", UuidV7.next(), UuidV7.next(), Money.of("1.00", "ETB"))))
			.isInstanceOf(GatewayOperationNotSupportedException.class);
		assertThat(this.fake.developmentOnly()).isTrue();
	}

	private static GatewayPaymentRequest request(UUID reference, String amount) {
		return new GatewayPaymentRequest("ET", reference, reference.toString(), "fake-wallet", Money.of(amount, "ETB"));
	}

	private static WebhookRequest request(String market, Map<String, String> headers, String body) {
		return new WebhookRequest(market, new HashMap<>(headers), body.getBytes(StandardCharsets.UTF_8), NOW, TOLERANCE);
	}

}
