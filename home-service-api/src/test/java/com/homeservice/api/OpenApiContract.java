package com.homeservice.api;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Reads the hand-written OpenAPI contract in {@code contracts/openapi/} for tests, and checks
 * JSON values against its schemas.
 * <p>
 * It resolves {@code $ref}s across the contract's files and supports the schema keywords the
 * contract uses ({@code type}, {@code properties}, {@code required},
 * {@code additionalProperties: false}, {@code items}, {@code enum}, {@code pattern},
 * {@code minimum}, {@code maximum} and {@code format: uuid}). Anything else in a schema is ignored
 * by {@link #violations}, so keep schemas within that set or extend this class.
 * <p>
 * {@link #of(Map)} reads any other OpenAPI document the same way, for example the one springdoc
 * derives from the controllers, which {@link OpenApiSurface} compares with the contract.
 */
public final class OpenApiContract {

	/** Tests run with home-service-api/ as the working directory. */
	static final Path ROOT = Path.of("..", "contracts", "openapi", "openapi.yaml").toAbsolutePath().normalize();

	static final Set<String> HTTP_METHODS = Set.of("get", "put", "post", "delete", "patch", "head", "options");

	/**
	 * The vendor extension that marks an operation as not implemented yet: {@code x-implementation:
	 * planned} (Plan §1.4: a contract merges before its implementation). {@code planned} is its only
	 * value.
	 */
	public static final String IMPLEMENTATION = "x-implementation";

	public static final String PLANNED = "planned";

	/** Stands in for the file name of a document that was not read from a file. */
	private static final Path IN_MEMORY = Path.of("in-memory-openapi.json").toAbsolutePath();

	private final Path root;

	private final Map<Path, Map<String, Object>> documents = new HashMap<>();

	private OpenApiContract(Path root) {
		this.root = root;
	}

	/** The contract, from {@code contracts/openapi/openapi.yaml} and the module files it references. */
	public static OpenApiContract load() {
		return new OpenApiContract(ROOT);
	}

	/** Another contract, from its root file and the files it references; for test fixtures. */
	public static OpenApiContract load(Path root) {
		return new OpenApiContract(root.toAbsolutePath().normalize());
	}

	/** A single-document OpenAPI description, for example parsed from JSON; its references must be local. */
	public static OpenApiContract of(Map<String, Object> document) {
		OpenApiContract contract = new OpenApiContract(IN_MEMORY);
		contract.documents.put(IN_MEMORY, document);
		return contract;
	}

	/** The root document's file, against which references such as {@code ./modules/shared.yaml#/...} resolve. */
	public Path root() {
		return root;
	}

	/** The path items of the root document, by path, with references resolved. */
	public Map<String, Node> pathItems() {
		Map<String, Node> items = new LinkedHashMap<>();
		paths().forEach((path, item) -> items.put(path, resolve(item, root)));
		return items;
	}

	/** Every operation in the contract, as {@code "GET /api/v1/markets"}. */
	public Set<String> operations() {
		Set<String> operations = new LinkedHashSet<>();
		paths().forEach((path, item) -> resolve(item, root).node().keySet().stream()
			.filter(HTTP_METHODS::contains)
			.forEach(method -> operations.add(method.toUpperCase(Locale.ROOT) + " " + path)));
		return operations;
	}

	/**
	 * The operations marked {@code x-implementation: planned}, as {@code "GET /api/v1/markets"}: in
	 * the contract, but not implemented yet.
	 */
	public Set<String> plannedOperations() {
		Set<String> planned = new LinkedHashSet<>();
		pathItems().forEach((path, item) -> item.node().keySet().stream()
			.filter(HTTP_METHODS::contains)
			.filter(method -> isPlanned(item.child(method)))
			.forEach(method -> planned.add(method.toUpperCase(Locale.ROOT) + " " + path)));
		return planned;
	}

	/**
	 * Whether an operation is marked {@code x-implementation: planned}.
	 * @throws IllegalArgumentException if the extension has another value
	 */
	public static boolean isPlanned(Node operation) {
		Object value = operation.node().get(IMPLEMENTATION);
		if (value == null) {
			return false;
		}
		if (!PLANNED.equals(value)) {
			throw new IllegalArgumentException(IMPLEMENTATION + " is '" + value + "' in " + operation.file()
					+ "; its only value is " + PLANNED + " (remove it once the operation is implemented)");
		}
		return true;
	}

	/** The response the contract documents for an operation and status, with its references resolved. */
	public Response response(String method, String path, int status) {
		Node item = resolve(child(paths(), path, "paths"), root);
		Node operation = item.child(method.toLowerCase(Locale.ROOT));
		Node response = operation.child("responses").child(Integer.toString(status));
		return new Response(this, response);
	}

	/** A schema or other node by reference relative to the root file, for example {@code ./modules/shared.yaml#/components/schemas/Problem}. */
	public Node at(String ref) {
		return resolve(Map.of("$ref", ref), root);
	}

	private Map<String, Object> paths() {
		return map(document(root).get("paths"), "paths");
	}

	/** Checks a JSON value (maps, lists, strings, numbers, booleans) against a schema. */
	public List<String> violations(@Nullable Object value, Node schema) {
		List<String> violations = new ArrayList<>();
		check(value, schema, "$", violations);
		return violations;
	}

	private void check(@Nullable Object value, Node schema, String at, List<String> violations) {
		Node resolved = resolve(schema);
		Map<String, Object> keywords = resolved.node();
		List<String> types = types(keywords.get("type"));
		if (value == null) {
			if (!types.isEmpty() && !types.contains("null")) {
				violations.add(at + ": null where the contract says " + types);
			}
			return;
		}
		if (!types.isEmpty() && types.stream().noneMatch(type -> hasType(value, type))) {
			violations.add(at + ": " + value.getClass().getSimpleName() + " " + value + " is not of type " + types);
			return;
		}
		if (keywords.get("enum") instanceof List<?> allowed && !allowed.contains(value)) {
			violations.add(at + ": " + value + " is not one of " + allowed);
		}
		if (value instanceof String text) {
			if (keywords.get("pattern") instanceof String pattern && !Pattern.compile(pattern).matcher(text).find()) {
				violations.add(at + ": '" + text + "' does not match " + pattern);
			}
			if ("uuid".equals(keywords.get("format")) && !isUuid(text)) {
				violations.add(at + ": '" + text + "' is not a UUID");
			}
		}
		if (value instanceof Number number) {
			if (keywords.get("minimum") instanceof Number minimum && number.doubleValue() < minimum.doubleValue()) {
				violations.add(at + ": " + number + " is below the minimum " + minimum);
			}
			if (keywords.get("maximum") instanceof Number maximum && number.doubleValue() > maximum.doubleValue()) {
				violations.add(at + ": " + number + " is above the maximum " + maximum);
			}
		}
		if (value instanceof Map<?, ?> object) {
			Map<String, Object> properties = keywords.containsKey("properties")
					? map(keywords.get("properties"), at + " properties") : Map.of();
			if (keywords.get("required") instanceof List<?> required) {
				required.stream()
					.filter(name -> !object.containsKey(name))
					.forEach(name -> violations.add(at + ": required property '" + name + "' is missing"));
			}
			object.forEach((name, propertyValue) -> {
				if (properties.containsKey(name)) {
					check(propertyValue, resolved.child("properties").child((String) name), at + "." + name, violations);
				}
				else if (Boolean.FALSE.equals(keywords.get("additionalProperties"))) {
					violations.add(at + ": property '" + name + "' is not in the contract");
				}
			});
		}
		if (value instanceof List<?> array && keywords.containsKey("items")) {
			for (int i = 0; i < array.size(); i++) {
				check(array.get(i), resolved.child("items"), at + "[" + i + "]", violations);
			}
		}
	}

	private static boolean hasType(Object value, String type) {
		return switch (type) {
			case "object" -> value instanceof Map;
			case "array" -> value instanceof List;
			case "string" -> value instanceof String;
			case "integer" -> value instanceof Integer || value instanceof Long || value instanceof java.math.BigInteger;
			case "number" -> value instanceof Number;
			case "boolean" -> value instanceof Boolean;
			default -> false;
		};
	}

	private static List<String> types(@Nullable Object type) {
		if (type instanceof String single) {
			return List.of(single);
		}
		if (type instanceof List<?> several) {
			return several.stream().map(String::valueOf).toList();
		}
		return List.of();
	}

	private static boolean isUuid(String text) {
		try {
			return UUID.fromString(text).toString().equals(text);
		}
		catch (IllegalArgumentException ex) {
			return false;
		}
	}

	Node resolve(Object node) {
		return (node instanceof Node resolved) ? resolve(resolved) : resolve(node, root);
	}

	/** Follows a node's {@code $ref}s, relative to the file it was read from. */
	public Node resolve(Node node) {
		return resolve(node.node(), node.file());
	}

	/** Follows {@code $ref}s (to this or another contract file) until a node without one. */
	private Node resolve(Object node, Path file) {
		Map<String, Object> map = map(node, file.toString());
		Path current = file;
		for (int hops = 0; map.get("$ref") instanceof String ref; hops++) {
			if (hops > 20) {
				throw new IllegalStateException("Reference cycle at " + ref + " in " + current);
			}
			int hash = ref.indexOf('#');
			Path target = (hash == 0) ? current : current.resolveSibling(ref.substring(0, hash)).normalize();
			Object found = document(target);
			for (String token : ref.substring(hash + 1).split("/")) {
				if (!token.isEmpty()) {
					String key = URLDecoder.decode(token, StandardCharsets.UTF_8).replace("~1", "/").replace("~0", "~");
					found = child(map(found, ref), key, ref);
				}
			}
			map = map(found, ref);
			current = target;
		}
		return new Node(map, current);
	}

	private Map<String, Object> document(Path file) {
		return documents.computeIfAbsent(file, path -> {
			try {
				Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
				return map(yaml.load(Files.readString(path)), path.toString());
			}
			catch (IOException ex) {
				throw new UncheckedIOException("Cannot read the contract file " + path, ex);
			}
		});
	}

	private static Object child(Map<String, Object> map, String key, String where) {
		Object value = map.get(key);
		if (value == null) {
			throw new IllegalArgumentException("The contract has no '" + key + "' in " + where);
		}
		return value;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> map(@Nullable Object value, String where) {
		if (value instanceof Map<?, ?> map) {
			return (Map<String, Object>) map;
		}
		throw new IllegalArgumentException("Expected an object in the contract at " + where + " but found " + value);
	}

	/** A contract node and the file it was read from, so relative references resolve correctly. */
	public record Node(Map<String, Object> node, Path file) {

		public Node child(String key) {
			return new Node(map(OpenApiContract.child(node, key, file + " " + key), key), file);
		}

		/** The elements of a list-valued keyword, such as {@code parameters} or {@code allOf}; empty if absent. */
		public List<Node> children(String key) {
			if (!(node.get(key) instanceof List<?> elements)) {
				return List.of();
			}
			return elements.stream().map(element -> new Node(map(element, file + " " + key), file)).toList();
		}

	}

	/** A documented response: its media types, schemas, example and headers. */
	public record Response(OpenApiContract contract, Node node) {

		public Set<String> mediaTypes() {
			return contract.resolve(node).child("content").node().keySet();
		}

		public Node schema(String mediaType) {
			return contract.resolve(node).child("content").child(mediaType).child("schema");
		}

		public @Nullable Object example(String mediaType) {
			return contract.resolve(node).child("content").child(mediaType).node().get("example");
		}

		public Set<String> headers() {
			Node resolved = contract.resolve(node);
			return resolved.node().containsKey("headers") ? resolved.child("headers").node().keySet() : Set.of();
		}

	}

}
