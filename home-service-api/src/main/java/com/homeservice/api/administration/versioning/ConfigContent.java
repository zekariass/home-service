package com.homeservice.api.administration.versioning;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

import org.jspecify.annotations.Nullable;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The content of a configuration version: a JSON object in one canonical form, with the SHA-256
 * hash of that form.
 * <p>
 * <b>Canonical form.</b> Object properties sorted by name (Java {@code String} order), no
 * whitespace, strings escaped as Jackson writes them, integers as plain digits, and decimals as
 * plain decimals with their scale kept ({@code 1.50} stays {@code 1.50}, {@code 1E+2} becomes
 * {@code 100}). Two contents that differ only in property order or whitespace are therefore equal
 * and have the same hash, in every environment, which is what lets an exported version be imported
 * as an identical one.
 * <p>
 * Content is configuration, never personal data. Money and rates belong in it as decimal strings
 * or decimal numbers with their currency, never as floating-point values.
 */
public final class ConfigContent {

	/**
	 * Reads decimals as {@code BigDecimal} with their scale, rejects duplicate properties and
	 * trailing content. Kept separate from the application's mapper so its settings cannot change
	 * a stored hash.
	 */
	private static final JsonMapper MAPPER = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
		.build();

	private final String json;

	private final String hash;

	private ConfigContent(String json) {
		this.json = json;
		this.hash = sha256(json);
	}

	/**
	 * Content from JSON text, which must be one JSON object.
	 * @throws InvalidConfigContentException if it is not valid JSON or not an object
	 */
	public static ConfigContent parse(String json) {
		Objects.requireNonNull(json, "json");
		JsonNode tree;
		try {
			tree = MAPPER.readTree(json);
		}
		catch (JacksonException ex) {
			throw new InvalidConfigContentException(List.of("content is not valid JSON: " + ex.getOriginalMessage()));
		}
		return of(tree);
	}

	/**
	 * Content from a JSON tree, which must be an object.
	 * @throws InvalidConfigContentException if it is not an object
	 */
	public static ConfigContent of(JsonNode tree) {
		Objects.requireNonNull(tree, "tree");
		if (!tree.isObject()) {
			throw new InvalidConfigContentException(List.of("content must be a JSON object"));
		}
		StringBuilder canonical = new StringBuilder();
		write(tree, canonical);
		return new ConfigContent(canonical.toString());
	}

	/**
	 * Content from a value that serialises to a JSON object, usually the owning module's record,
	 * for example {@code ConfigContent.from(new CancellationPolicy(...))}.
	 * @throws InvalidConfigContentException if it does not serialise to an object
	 */
	public static ConfigContent from(Object value) {
		Objects.requireNonNull(value, "value");
		return of(MAPPER.valueToTree(value));
	}

	/** The canonical JSON text, exactly as hashed and stored. */
	public String json() {
		return this.json;
	}

	/** The SHA-256 hash of {@link #json()} in UTF-8, as 64 lower-case hex digits. */
	public String hash() {
		return this.hash;
	}

	/** The content as a JSON tree (a fresh copy each time). */
	public JsonNode tree() {
		return MAPPER.readTree(this.json);
	}

	/**
	 * The content read as the owning module's type, for example
	 * {@code content.read(CancellationPolicy.class)}.
	 */
	public <T> T read(Class<T> type) {
		return MAPPER.readValue(this.json, type);
	}

	@Override
	public boolean equals(@Nullable Object other) {
		return (other instanceof ConfigContent that) && this.json.equals(that.json);
	}

	@Override
	public int hashCode() {
		return this.json.hashCode();
	}

	@Override
	public String toString() {
		return "ConfigContent[sha256=" + this.hash + "]";
	}

	/** The canonical text of any JSON value, for diffs and bundles. */
	static String canonical(JsonNode node) {
		StringBuilder out = new StringBuilder();
		write(node, out);
		return out.toString();
	}

	static JsonNode readTree(String json) {
		return MAPPER.readTree(json);
	}

	static JsonMapper mapper() {
		return MAPPER;
	}

	private static void write(JsonNode node, StringBuilder out) {
		switch (node.getNodeType()) {
			case OBJECT -> {
				List<String> names = new ArrayList<>(node.propertyNames());
				names.sort(null);
				out.append('{');
				for (int i = 0; i < names.size(); i++) {
					if (i > 0) {
						out.append(',');
					}
					String name = names.get(i);
					out.append(quote(name)).append(':');
					write(Objects.requireNonNull(node.get(name)), out);
				}
				out.append('}');
			}
			case ARRAY -> {
				out.append('[');
				for (int i = 0; i < node.size(); i++) {
					if (i > 0) {
						out.append(',');
					}
					write(node.get(i), out);
				}
				out.append(']');
			}
			case STRING -> out.append(quote(node.asString()));
			case NUMBER -> out.append(
					node.isIntegralNumber() ? node.bigIntegerValue().toString() : node.decimalValue().toPlainString());
			case BOOLEAN -> out.append(node.booleanValue());
			case NULL -> out.append("null");
			default -> throw new InvalidConfigContentException(
					List.of("content may only hold JSON values, not " + node.getNodeType()));
		}
	}

	private static String quote(String value) {
		return MAPPER.writeValueAsString(value);
	}

	static String sha256(String text) {
		try {
			return HexFormat.of()
				.formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 is not available", ex);
		}
	}

}
