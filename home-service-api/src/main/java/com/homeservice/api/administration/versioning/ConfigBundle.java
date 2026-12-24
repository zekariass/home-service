package com.homeservice.api.administration.versioning;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.core.util.DefaultIndenter;
import tools.jackson.core.util.DefaultPrettyPrinter;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * One published configuration version exported for another environment (Design §5.6, promotion
 * between environments), for example from staging to production. {@link #toJson()} writes it as
 * readable, indented JSON that can be reviewed, stored and sent; {@link #fromJson} reads it back
 * and checks that the content still matches its hash.
 * <p>
 * The content travels in its canonical form, so the version imported from a bundle has exactly
 * the content and hash of the exported one. Version numbers and IDs are per environment: the
 * bundle records the source's, and the target gives the imported version its own.
 *
 * @param sourceEnvironment the environment it was exported from
 * @param exportedAt when
 * @param marketId the market it configures; market IDs are the same in every environment
 * @param type the {@link ConfigType#name() type name}
 * @param key the configured thing
 * @param sourceVersionId the version's ID in the source environment
 * @param sourceVersionNumber its version number there
 * @param schemaVersion the format version of its content
 * @param sourceEffectiveFrom from when it is active in the source environment (for information;
 * the importer chooses the effective time in the target)
 * @param changeSummary the maker's description of the change, if any
 * @param content the content
 */
public record ConfigBundle(String sourceEnvironment, Instant exportedAt, UUID marketId, String type, String key,
		UUID sourceVersionId, int sourceVersionNumber, int schemaVersion, Instant sourceEffectiveFrom,
		@Nullable String changeSummary, ConfigContent content) {

	/** The bundle format, written as the {@code format} property. */
	public static final String FORMAT = "home-service.config-version-bundle/1";

	private static final JsonMapper MAPPER = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
		.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
		.enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
		.enable(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN)
		.build();

	/** Two-space indents and {@code \n} line ends on every platform. */
	private static final DefaultPrettyPrinter PRINTER = new DefaultPrettyPrinter()
		.withObjectIndenter(new DefaultIndenter("  ", "\n"));

	public ConfigBundle {
		Objects.requireNonNull(sourceEnvironment, "sourceEnvironment");
		Objects.requireNonNull(exportedAt, "exportedAt");
		Objects.requireNonNull(marketId, "marketId");
		Objects.requireNonNull(type, "type");
		ConfigVersionRef.checkKey(key);
		Objects.requireNonNull(sourceVersionId, "sourceVersionId");
		Objects.requireNonNull(sourceEffectiveFrom, "sourceEffectiveFrom");
		Objects.requireNonNull(content, "content");
	}

	/** The SHA-256 hash of the content, as written in the bundle. */
	public String contentHash() {
		return this.content.hash();
	}

	/** The bundle as indented JSON, the content included as a JSON object. */
	public String toJson() {
		ObjectNode root = MAPPER.createObjectNode();
		root.put("format", FORMAT);
		root.put("sourceEnvironment", this.sourceEnvironment);
		root.put("exportedAt", this.exportedAt.toString());
		root.put("marketId", this.marketId.toString());
		root.put("type", this.type);
		root.put("key", this.key);
		root.put("sourceVersionId", this.sourceVersionId.toString());
		root.put("sourceVersionNumber", this.sourceVersionNumber);
		root.put("schemaVersion", this.schemaVersion);
		root.put("sourceEffectiveFrom", this.sourceEffectiveFrom.toString());
		if (this.changeSummary != null) {
			root.put("changeSummary", this.changeSummary);
		}
		root.put("contentHash", contentHash());
		root.set("content", this.content.tree());
		return MAPPER.writer().with(PRINTER).writeValueAsString(root) + "\n";
	}

	/**
	 * Reads a bundle written by {@link #toJson()}.
	 * @throws InvalidConfigBundleException if it is malformed, of another format, or its content
	 * does not match its content hash
	 */
	public static ConfigBundle fromJson(String json) {
		Objects.requireNonNull(json, "json");
		JsonNode root;
		try {
			root = MAPPER.readTree(json);
		}
		catch (JacksonException ex) {
			throw new InvalidConfigBundleException("Config bundle is not valid JSON: " + ex.getOriginalMessage(), ex);
		}
		if (!root.isObject()) {
			throw new InvalidConfigBundleException("Config bundle must be a JSON object");
		}
		String format = text(root, "format");
		if (!FORMAT.equals(format)) {
			throw new InvalidConfigBundleException("Unknown config bundle format '%s', expected '%s'".formatted(format,
					FORMAT));
		}
		JsonNode contentNode = root.get("content");
		if (contentNode == null || !contentNode.isObject()) {
			throw new InvalidConfigBundleException("Config bundle has no content object");
		}
		ConfigContent content = ConfigContent.of(contentNode);
		String expectedHash = text(root, "contentHash");
		if (!content.hash().equals(expectedHash)) {
			throw new InvalidConfigBundleException(
					"Config bundle content does not match its content hash: it was changed after export");
		}
		JsonNode summary = root.get("changeSummary");
		try {
			return new ConfigBundle(text(root, "sourceEnvironment"), Instant.parse(text(root, "exportedAt")),
					UUID.fromString(text(root, "marketId")), text(root, "type"), text(root, "key"),
					UUID.fromString(text(root, "sourceVersionId")), integer(root, "sourceVersionNumber"),
					integer(root, "schemaVersion"), Instant.parse(text(root, "sourceEffectiveFrom")),
					(summary != null && summary.isString()) ? summary.asString() : null, content);
		}
		catch (DateTimeParseException | IllegalArgumentException ex) {
			throw new InvalidConfigBundleException("Config bundle is malformed: " + ex.getMessage(), ex);
		}
	}

	private static String text(JsonNode root, String property) {
		JsonNode value = root.get(property);
		if (value == null || !value.isString()) {
			throw new InvalidConfigBundleException("Config bundle property '" + property + "' must be a string");
		}
		return value.asString();
	}

	private static int integer(JsonNode root, String property) {
		JsonNode value = root.get(property);
		if (value == null || !value.isIntegralNumber() || !value.canConvertToInt()) {
			throw new InvalidConfigBundleException("Config bundle property '" + property + "' must be an integer");
		}
		return value.intValue();
	}

}
