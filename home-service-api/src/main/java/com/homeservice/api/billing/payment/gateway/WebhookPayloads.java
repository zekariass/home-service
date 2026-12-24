package com.homeservice.api.billing.payment.gateway;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Redaction of a JSON webhook payload for {@link PaymentGateway#redactWebhookPayload}, keeping every
 * other value exactly (Design §10.10: "Every raw webhook payload is stored, unchanged, for audit,
 * with any sensitive fields redacted").
 * <p>
 * A plain {@code JsonMapper} reads JSON numbers as {@code double} and writes them back changed:
 * {@code 1250.10} becomes {@code 1250.1} and {@code 12345678901234567.89} becomes
 * {@code 1.2345678901234568E16}, so the audit copy would show another amount than the gateway sent.
 * This mapper reads every number as {@code BigDecimal} or {@code BigInteger}, keeps trailing zeros
 * and writes decimals in plain notation. Every adapter redacts through {@link #redact}.
 * <p>
 * Redaction is value-preserving, not byte-preserving: every value means the same after it, but the
 * text is written anew, so whitespace, string escapes and exponent notation ({@code 1.5e2} becomes
 * {@code 150}) are normalised. The raw body's SHA-256 is what proves the bytes received.
 */
public final class WebhookPayloads {

	/** What an unreadable payload is stored as: nothing in it can be told apart, so nothing is kept. */
	public static final String UNREADABLE = "{}";

	private static final JsonMapper EXACT = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS, DeserializationFeature.USE_BIG_INTEGER_FOR_INTS)
		.enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
		.enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
		.build();

	private WebhookPayloads() {
	}

	/**
	 * The payload with {@code redaction} applied to its top-level object, and every value it does not
	 * change written back with the same value (numbers exactly, in plain notation). A payload that is not a JSON object is stored
	 * as {@link #UNREADABLE}.
	 * @param redaction masks the sensitive fields, in place
	 */
	public static String redact(String payload, Consumer<ObjectNode> redaction) {
		Objects.requireNonNull(redaction, "redaction");
		JsonNode event;
		try {
			event = EXACT.readTree(payload);
		}
		catch (JacksonException unreadable) {
			return UNREADABLE;
		}
		if (!(event instanceof ObjectNode object)) {
			return UNREADABLE;
		}
		redaction.accept(object);
		return EXACT.writeValueAsString(object);
	}

	/** Replaces every property of the object at {@code path} (for example {@code data}, {@code payer}) with {@code mask}. */
	public static void maskObject(ObjectNode event, String mask, String... path) {
		JsonNode node = event;
		for (String name : path) {
			node = node.path(name);
		}
		if (node instanceof ObjectNode target) {
			List.copyOf(target.propertyNames()).forEach(name -> target.put(name, mask));
		}
	}

}
