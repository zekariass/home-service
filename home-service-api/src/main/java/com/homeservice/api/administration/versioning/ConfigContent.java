package com.homeservice.api.administration.versioning;

import java.math.BigDecimal;
import java.math.BigInteger;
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
 * <b>Canonical form.</b> Object properties sorted by name in UTF-16 code-unit order (Java
 * {@code String} order, as in RFC 8785), no whitespace, strings escaped by this class's own fixed
 * rules (RFC 8785: {@code \"}, {@code \\}, {@code \b \f \n \r \t}, other control characters
 * as lower-case <code>&#92;u00xx</code>, everything else as is), integers as plain digits, and decimals as
 * plain decimals with their scale kept ({@code 1.50} stays {@code 1.50}, {@code 1E+2} becomes
 * {@code 100}). Two contents that differ only in property order or whitespace are therefore equal
 * and have the same hash, in every environment and with every library version, which is what lets
 * an exported version be imported as an identical one.
 * <p>
 * <b>Unicode.</b> Strings are kept exactly as given, not normalised: send text in Unicode
 * normalisation form C (NFC), as browsers and the apps produce it, or two visually identical
 * Amharic labels can hash differently. The hash is over UTF-8; the database must be UTF8 (the
 * migration checks it).
 * <p>
 * <b>Numbers.</b> Exact only: integers and decimals of at most {@value #MAX_INTEGER_DIGITS}
 * integer digits and {@value #MAX_FRACTION_DIGITS} fraction digits. Floating-point values
 * ({@code double}, {@code float}) are refused, so money cannot enter as a float.
 * <p>
 * Content is configuration, never personal data. Money and rates belong in it as decimal strings
 * or decimal numbers with their currency.
 */
public final class ConfigContent {

	/** The most integer digits a number may have. */
	public static final int MAX_INTEGER_DIGITS = 30;

	/** The most fraction digits a decimal may have. */
	public static final int MAX_FRACTION_DIGITS = 18;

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
	 * Content exactly as it was stored, for the version store only: the text is kept as is and
	 * not canonicalised again, so a stored version always reads back with its stored hash, whatever
	 * library versions run later. The database guarantees that the stored hash is the hash of this
	 * text. Everything else creates content with {@link #parse}, {@link #of} or {@link #from}.
	 */
	public static ConfigContent ofStored(String storedJson) {
		return new ConfigContent(Objects.requireNonNull(storedJson, "storedJson"));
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
					quote(name, out);
					out.append(':');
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
			case STRING -> quote(node.asString(), out);
			case NUMBER -> out.append(number(node));
			case BOOLEAN -> out.append(node.booleanValue());
			case NULL -> out.append("null");
			default -> throw new InvalidConfigContentException(
					List.of("content may only hold JSON values, not " + node.getNodeType()));
		}
	}

	private static String number(JsonNode node) {
		if (node.isDouble() || node.isFloat()) {
			throw new InvalidConfigContentException(List.of("content must not hold floating-point numbers ("
					+ node.asString() + "): use exact decimals or decimal strings"));
		}
		if (node.isIntegralNumber()) {
			BigInteger value = node.bigIntegerValue();
			if (value.abs().toString().length() > MAX_INTEGER_DIGITS) {
				throw tooLarge();
			}
			return value.toString();
		}
		BigDecimal value = node.decimalValue();
		// Checked before toPlainString, which would otherwise build a huge string for 1E+999999999.
		if (value.precision() - value.scale() > MAX_INTEGER_DIGITS || value.scale() > MAX_FRACTION_DIGITS) {
			throw tooLarge();
		}
		return value.toPlainString();
	}

	private static InvalidConfigContentException tooLarge() {
		return new InvalidConfigContentException(List.of("content numbers may have at most " + MAX_INTEGER_DIGITS
				+ " integer digits and " + MAX_FRACTION_DIGITS + " fraction digits"));
	}

	/** RFC 8785 string escaping, independent of any JSON library's choices. */
	private static void quote(String value, StringBuilder out) {
		out.append('"');
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			switch (c) {
				case '"' -> out.append("\\\"");
				case '\\' -> out.append("\\\\");
				case '\b' -> out.append("\\b");
				case '\f' -> out.append("\\f");
				case '\n' -> out.append("\\n");
				case '\r' -> out.append("\\r");
				case '\t' -> out.append("\\t");
				default -> {
					if (c < 0x20) {
						out.append("\\u00").append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 0xF, 16));
					}
					else {
						out.append(c);
					}
				}
			}
		}
		out.append('"');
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
