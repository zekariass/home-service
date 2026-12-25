package com.homeservice.api.billing.payment.gateway.fake;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import com.homeservice.api.billing.PaymentFailureReason;
import com.homeservice.api.billing.payment.gateway.GatewayCheckout;
import com.homeservice.api.billing.payment.gateway.GatewayException;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentLookup;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentRequest;
import com.homeservice.api.billing.payment.gateway.GatewayPaymentStatus;
import com.homeservice.api.billing.payment.gateway.GatewayVerification;
import com.homeservice.api.billing.payment.gateway.GatewayWebhookEvent;
import com.homeservice.api.billing.payment.gateway.MalformedWebhookException;
import com.homeservice.api.billing.payment.gateway.PaymentGateway;
import com.homeservice.api.billing.payment.gateway.VerifiedWebhook;
import com.homeservice.api.billing.payment.gateway.WebhookRejectedException;
import com.homeservice.api.billing.payment.gateway.WebhookRequest;
import com.homeservice.api.billing.payment.gateway.WebhookPayloads;
import com.homeservice.api.billing.payment.gateway.WebhookSignatures;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The fake gateway for local development and tests (Design §15.11: "every gateway adapter has a
 * fake"). It keeps its payments in memory, in this instance only, and calls nothing.
 * <ul>
 * <li>{@link #createPayment} is idempotent per idempotency key and returns a hosted checkout URL on
 * a reserved domain ({@code .invalid}) that nothing serves.</li>
 * <li>A payment stays {@code PENDING} until a test or developer completes it ({@link #complete}) or
 * fails it ({@link #fail}); {@link #verify} reports that state.</li>
 * <li>Webhooks are signed like a real gateway's: header {@code Fake-Signature: t=<epoch seconds>,
 * v1=<hex HMAC-SHA256 of "t." + body>}, with a random secret per market generated when the instance
 * starts (never configured, never stored). {@link #webhook} builds a signed one.</li>
 * <li>Payloads carry a fake payer's name and phone number, which {@link #redactWebhookPayload}
 * masks, so redaction is exercised like a real gateway's.</li>
 * </ul>
 * It exists only with the {@code local} or {@code test} profile, and the router also refuses to
 * start when a market routes to it without one of them, or with {@code staging} or {@code prod}
 * ({@link #developmentOnly()}): two independent gates.
 */
@Component
@Profile(FakePaymentGateway.PROFILES)
public class FakePaymentGateway implements PaymentGateway {

	/** The gateway's ID: in configuration, as the webhook source and in the webhook URL. */
	public static final String ID = "fake";

	static final Duration CALL_TIMEOUT = Duration.ofSeconds(1);

	/** The profiles the fake exists in. */
	public static final String PROFILES = "(local | test) & !(staging | prod)";

	/** The signature header. */
	public static final String SIGNATURE_HEADER = "fake-signature";

	/** A failure code the fake reports for a failed payment. */
	public static final String DECLINED = "declined";

	private static final Pattern SIGNATURE = Pattern.compile("t=(\\d{1,12}),v1=([0-9a-f]{64})");

	private static final String MASK = "[redacted]";

	private static final JsonMapper JSON = JsonMapper.shared();

	private final Map<UUID, FakePayment> payments = new ConcurrentHashMap<>();

	private final Map<String, byte[]> secrets = new ConcurrentHashMap<>();

	private final AtomicReference<@Nullable GatewayException> nextCreationFailure = new AtomicReference<>();

	private final AtomicReference<@Nullable GatewayException> nextVerifyFailure = new AtomicReference<>();

	private final AtomicReference<@Nullable GatewayException> nextLostAnswer = new AtomicReference<>();

	private final SecureRandom random = new SecureRandom();

	private final Clock clock;

	FakePaymentGateway(Clock clock) {
		this.clock = clock;
	}

	@Override
	public String id() {
		return ID;
	}

	/** The fake answers at once, in memory. */
	@Override
	public Duration callTimeout() {
		return CALL_TIMEOUT;
	}

	@Override
	public boolean developmentOnly() {
		return true;
	}

	@Override
	public PaymentFailureReason failureReason(@Nullable String failureCode) {
		return DECLINED.equals(failureCode) ? PaymentFailureReason.DECLINED : PaymentFailureReason.OTHER;
	}

	@Override
	public GatewayCheckout createPayment(GatewayPaymentRequest request) {
		GatewayException failure = this.nextCreationFailure.getAndSet(null);
		if (failure != null) {
			throw failure;
		}
		// Kept without the phone number to prompt: the fake prompts nobody, and keeps no personal data.
		GatewayPaymentRequest kept = new GatewayPaymentRequest(request.marketCode(), request.merchantReference(),
				request.idempotencyKey(), request.method(), request.amount());
		FakePayment payment = this.payments.computeIfAbsent(request.merchantReference(),
				reference -> new FakePayment(kept, "fake_tx_" + UuidV7.next()));
		if (!payment.request.idempotencyKey().equals(request.idempotencyKey())
				|| !payment.request.amount().equals(request.amount())) {
			throw new GatewayException("The reference was used for another payment", true, "duplicate-reference");
		}
		payment.creationRequests.incrementAndGet();
		GatewayException lost = this.nextLostAnswer.getAndSet(null);
		if (lost != null) {
			throw lost;
		}
		// A payment approved on the customer's phone has no hosted checkout page to send them to.
		URI checkoutUrl = (request.phoneNumber() != null) ? null
				: URI.create("https://checkout.fake-gateway.invalid/pay/" + payment.transactionId);
		return new GatewayCheckout(payment.transactionId, checkoutUrl);
	}

	@Override
	public GatewayVerification verify(GatewayPaymentLookup lookup) {
		GatewayException failure = this.nextVerifyFailure.getAndSet(null);
		if (failure != null) {
			throw failure;
		}
		FakePayment payment = this.payments.get(lookup.merchantReference());
		if (payment == null) {
			return new GatewayVerification(GatewayPaymentStatus.NOT_FOUND, lookup.merchantReference(), null, null, null);
		}
		GatewayPaymentStatus status = payment.status.get();
		return new GatewayVerification(status, lookup.merchantReference(), payment.request.amount(),
				payment.transactionId,
				(status == GatewayPaymentStatus.FAILED) ? DECLINED : null);
	}

	@Override
	public VerifiedWebhook verifyWebhook(WebhookRequest request) {
		String header = request.headers().get(SIGNATURE_HEADER);
		if (header == null) {
			throw new WebhookRejectedException("The webhook has no " + SIGNATURE_HEADER + " header");
		}
		Matcher signature = SIGNATURE.matcher(header);
		if (!signature.matches()) {
			throw new WebhookRejectedException("The " + SIGNATURE_HEADER + " header is not t=...,v1=...");
		}
		String expected = WebhookSignatures.hmacSha256Hex(secret(request.marketCode()), signature.group(1) + ".",
				request.body());
		if (!WebhookSignatures.matches(expected, signature.group(2))) {
			throw new WebhookRejectedException("The webhook's signature does not match");
		}
		WebhookSignatures.requireFresh(Instant.ofEpochSecond(Long.parseLong(signature.group(1))),
				request.receivedAt(), request.tolerance());
		JsonNode event = read(new String(request.body(), StandardCharsets.UTF_8));
		return new VerifiedWebhook(eventId(event), Map.of(SIGNATURE_HEADER, header));
	}

	@Override
	public GatewayWebhookEvent parseWebhook(String payload) {
		JsonNode event = read(payload);
		JsonNode reference = event.path("data").path("reference");
		UUID merchantReference = null;
		if (reference.isString()) {
			try {
				merchantReference = UUID.fromString(reference.asString());
			}
			catch (IllegalArgumentException notOurs) {
				merchantReference = null;
			}
		}
		JsonNode type = event.path("type");
		return new GatewayWebhookEvent(eventId(event), type.isString() ? type.asString() : "unknown", merchantReference);
	}

	@Override
	public String redactWebhookPayload(String payload) {
		return WebhookPayloads.redact(payload, event -> WebhookPayloads.maskObject(event, MASK, "data", "payer"));
	}

	// --- Driving the fake (tests and local development) ---

	/** The customer completed the payment: verify now reports it succeeded. */
	public void complete(UUID merchantReference) {
		require(merchantReference).status.set(GatewayPaymentStatus.SUCCEEDED);
	}

	/** The payment failed (declined, cancelled): verify now reports it failed. */
	public void fail(UUID merchantReference) {
		require(merchantReference).status.set(GatewayPaymentStatus.FAILED);
	}

	/** The fake's payment for this reference, if it was created. */
	public Optional<FakePaymentSnapshot> payment(UUID merchantReference) {
		return Optional.ofNullable(this.payments.get(merchantReference))
			.map(payment -> new FakePaymentSnapshot(payment.transactionId, payment.request.amount(),
					payment.status.get(), payment.creationRequests.get()));
	}

	/** The next {@link #createPayment} throws this, once. */
	public void failNextCreation(GatewayException failure) {
		this.nextCreationFailure.set(failure);
	}

	/**
	 * The next {@link #createPayment} creates the payment and then throws this, once, as if its
	 * answer had been lost on the way back (a timeout).
	 */
	public void loseNextCreationAnswer(GatewayException failure) {
		this.nextLostAnswer.set(failure);
	}

	/** The next {@link #verify} throws this, once. */
	public void failNextVerify(GatewayException failure) {
		this.nextVerifyFailure.set(failure);
	}

	/**
	 * A webhook as the fake gateway sends it for the market with this code: its body, and the
	 * signature header over it signed at {@code signedAt}.
	 */
	public SignedWebhook webhook(String marketCode, String body, Instant signedAt) {
		long seconds = signedAt.getEpochSecond();
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		String signature = WebhookSignatures.hmacSha256Hex(secret(marketCode), seconds + ".", bytes);
		return new SignedWebhook(body, Map.of(SIGNATURE_HEADER, "t=" + seconds + ",v1=" + signature));
	}

	/**
	 * The body of a fake webhook about the payment with this reference, in the fake's format, with a
	 * fake payer.
	 * @param type for example {@code payment.succeeded}
	 */
	public String webhookBody(String eventId, String type, UUID merchantReference) {
		FakePayment payment = require(merchantReference);
		ObjectNode event = JSON.createObjectNode();
		event.put("id", eventId);
		event.put("type", type);
		event.put("created", this.clock.instant().toString());
		ObjectNode data = event.putObject("data");
		data.put("reference", merchantReference.toString());
		data.put("transaction", payment.transactionId);
		data.put("amount", payment.request.amount().amount().toPlainString());
		data.put("currency", payment.request.amount().currency());
		data.put("method", payment.request.method());
		ObjectNode payer = data.putObject("payer");
		payer.put("name", "Test Payer");
		payer.put("phone", "+251900000000");
		return JSON.writeValueAsString(event);
	}

	private FakePayment require(UUID merchantReference) {
		FakePayment payment = this.payments.get(merchantReference);
		if (payment == null) {
			throw new IllegalArgumentException("The fake gateway has no payment " + merchantReference);
		}
		return payment;
	}

	private byte[] secret(String marketCode) {
		return this.secrets.computeIfAbsent(marketCode, code -> {
			byte[] secret = new byte[32];
			this.random.nextBytes(secret);
			return secret;
		});
	}

	private static JsonNode read(String payload) {
		try {
			JsonNode event = JSON.readTree(payload);
			if (event == null || !event.isObject()) {
				throw new MalformedWebhookException("A fake webhook is a JSON object");
			}
			return event;
		}
		catch (JacksonException unreadable) {
			throw new MalformedWebhookException("A fake webhook is a JSON object");
		}
	}

	private static String eventId(JsonNode event) {
		JsonNode id = event.path("id");
		if (!id.isString() || id.asString().isBlank() || id.asString().length() > 200) {
			throw new MalformedWebhookException("A fake webhook has an event ID");
		}
		return id.asString();
	}

	/** A webhook ready to send: its body and headers. */
	public record SignedWebhook(String body, Map<String, String> headers) {

		public SignedWebhook {
			Objects.requireNonNull(body, "body");
			headers = Map.copyOf(new HashMap<>(headers));
		}

	}

	/**
	 * What the fake gateway holds for one payment.
	 * @param creationRequests how many times {@link #createPayment} was asked for it (the gateway
	 * created it once whatever the number)
	 */
	public record FakePaymentSnapshot(String transactionId, Money amount, GatewayPaymentStatus status,
			int creationRequests) {

	}

	private static final class FakePayment {

		final GatewayPaymentRequest request;

		final String transactionId;

		final AtomicReference<GatewayPaymentStatus> status = new AtomicReference<>(GatewayPaymentStatus.PENDING);

		final AtomicInteger creationRequests = new AtomicInteger();

		FakePayment(GatewayPaymentRequest request, String transactionId) {
			this.request = request;
			this.transactionId = transactionId;
		}

	}

}
