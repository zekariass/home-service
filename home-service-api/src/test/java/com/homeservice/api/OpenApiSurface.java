package com.homeservice.api;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.OpenApiContract.Node;

/**
 * The part of an OpenAPI document that the controllers determine, flattened into comparable facts,
 * so that the contract can be compared with the document springdoc derives from the running
 * application ({@link ApiContractIntegrationTest}).
 * <p>
 * For every operation ({@code GET /api/v1/markets/{code}}) the facts are:
 * <ul>
 * <li>each parameter, by location and name: required or optional, and its type;</li>
 * <li>the request body: required or optional, its media types, and its schema;</li>
 * <li>each success (2xx) status: with or without a body, and the body's schema.</li>
 * </ul>
 * A schema is flattened into one fact per JSON path, such as {@code response 200 $.items[].code}
 * with the value {@code string}: its type (the {@code "null"} type dropped), {@code enum} values,
 * the formats that follow from a Java type ({@code uuid}, {@code date}, {@code date-time}), every
 * property, array items, map values ({@code .*}) and the members of {@code allOf}, {@code oneOf}
 * and {@code anyOf}. Schema names are not compared, so {@code MarketResponse} in the code matches
 * {@code Market} in the contract.
 * <p>
 * Not compared, because springdoc cannot derive them from the code: descriptions, examples,
 * patterns, length and number limits, which properties are required, error (4xx and 5xx)
 * responses, response headers and response media types. The behaviour tests of each module (for
 * example {@code MarketsContractIntegrationTest}) check those against real responses.
 * <p>
 * Conventions this relies on: a controller declares a success status other than 200 with
 * {@code @ResponseStatus}, and a type that Jackson serialises differently from its fields keeps
 * the Jackson annotations (such as {@code @JsonProperty} or {@code @JsonIgnore}) that say so.
 */
public final class OpenApiSurface {

	private static final Set<String> COMPARED_FORMATS = Set.of("uuid", "date", "date-time");

	private static final List<String> COMPOSITIONS = List.of("allOf", "oneOf", "anyOf");

	private final OpenApiContract document;

	private final SortedMap<String, SortedMap<String, String>> operations = new TreeMap<>();

	private OpenApiSurface(OpenApiContract document) {
		this.document = document;
	}

	/**
	 * The surface of every operation whose path passes the filter.
	 * @param ignoredParameters parameters to leave out, as {@code "header x-market"} (location, then
	 * name; header names in lower case), for example those that filters handle for every request
	 */
	public static OpenApiSurface of(OpenApiContract document, Predicate<String> paths, Set<String> ignoredParameters) {
		OpenApiSurface surface = new OpenApiSurface(document);
		document.pathItems().forEach((path, item) -> {
			if (!paths.test(path)) {
				return;
			}
			for (String method : item.node().keySet()) {
				if (OpenApiContract.HTTP_METHODS.contains(method)) {
					SortedMap<String, String> facts = new TreeMap<>();
					surface.describe(item, item.child(method), ignoredParameters, facts);
					surface.operations.put(method.toUpperCase(Locale.ROOT) + " " + path, facts);
				}
			}
		});
		return surface;
	}

	/** The (location, name) keys of the parameters a document's components define, for {@link #of}. */
	public static Set<String> parameterKeys(OpenApiContract document, Node parameters) {
		Set<String> keys = new TreeSet<>();
		parameters.node().keySet().forEach(name -> keys.add(parameterKey(document.resolve(parameters.child(name)))));
		return keys;
	}

	public Set<String> operations() {
		return operations.keySet();
	}

	/** The facts of one operation, by name, for example {@code "parameter path code" -> "required string"}. */
	public SortedMap<String, String> facts(String operation) {
		return operations.getOrDefault(operation, new TreeMap<>());
	}

	/**
	 * Every way the implementation differs from the contract, one readable line each. Empty when
	 * they match.
	 */
	public static List<String> differences(OpenApiSurface contract, OpenApiSurface implementation) {
		List<String> differences = new ArrayList<>();
		Set<String> operations = new TreeSet<>(contract.operations());
		operations.addAll(implementation.operations());
		for (String operation : operations) {
			if (!implementation.operations.containsKey(operation)) {
				differences.add(operation + ": in the contract, but not implemented");
				continue;
			}
			if (!contract.operations.containsKey(operation)) {
				differences.add(operation + ": implemented, but not in the contract");
				continue;
			}
			Map<String, String> documented = contract.facts(operation);
			Map<String, String> implemented = implementation.facts(operation);
			Set<String> facts = new TreeSet<>(documented.keySet());
			facts.addAll(implemented.keySet());
			List<String> oneSided = new ArrayList<>();
			for (String fact : facts) {
				if (oneSided.stream().anyMatch(parent -> isBelow(fact, parent))) {
					// Already reported with the response, property or item it belongs to.
					continue;
				}
				String expected = documented.get(fact);
				String actual = implemented.get(fact);
				if (expected == null) {
					oneSided.add(fact);
					differences.add(operation + ": " + fact + " is implemented (" + actual + "), but not in the contract");
				}
				else if (actual == null) {
					oneSided.add(fact);
					differences.add(operation + ": " + fact + " is in the contract (" + expected + "), but not implemented");
				}
				else if (!expected.equals(actual)) {
					differences.add(operation + ": " + fact + " is " + expected + " in the contract, but " + actual
							+ " in the implementation");
				}
			}
		}
		return differences;
	}

	/** Whether a fact describes part of another, such as {@code response 200 $.a.b} of {@code response 200 $.a}. */
	private static boolean isBelow(String fact, String parent) {
		return fact.length() > parent.length() && fact.startsWith(parent)
				&& " .[<".indexOf(fact.charAt(parent.length())) >= 0;
	}

	private void describe(Node item, Node operation, Set<String> ignoredParameters, Map<String, String> facts) {
		Map<String, Node> parameters = new TreeMap<>();
		for (Node parameter : item.children("parameters")) {
			Node resolved = document.resolve(parameter);
			parameters.put(parameterKey(resolved), resolved);
		}
		for (Node parameter : operation.children("parameters")) {
			Node resolved = document.resolve(parameter);
			parameters.put(parameterKey(resolved), resolved);
		}
		parameters.forEach((key, parameter) -> {
			if (!ignoredParameters.contains(key)) {
				boolean required = Boolean.TRUE.equals(parameter.node().get("required"));
				String type = parameter.node().containsKey("schema") ? type(document.resolve(parameter.child("schema")))
						: "any";
				facts.put("parameter " + key, (required ? "required " : "optional ") + type);
			}
		});

		if (operation.node().containsKey("requestBody")) {
			Node body = document.resolve(operation.child("requestBody"));
			facts.put("request body", Boolean.TRUE.equals(body.node().get("required")) ? "required" : "optional");
			if (body.node().containsKey("content")) {
				Node content = body.child("content");
				facts.put("request body media types", String.join(", ", new TreeSet<>(content.node().keySet())));
				firstSchema(content).ifPresent(schema -> flatten(schema, "request $", facts, new ArrayDeque<>()));
			}
		}

		if (operation.node().containsKey("responses")) {
			Node responses = operation.child("responses");
			for (String status : responses.node().keySet()) {
				if (!status.startsWith("2")) {
					continue;
				}
				Node response = document.resolve(responses.child(status));
				Optional<Node> schema = response.node().containsKey("content") ? firstSchema(response.child("content"))
						: Optional.<Node>empty();
				facts.put("response " + status, schema.isPresent() ? "with a body" : "no body");
				schema.ifPresent(body -> flatten(body, "response " + status + " $", facts, new ArrayDeque<>()));
			}
		}
	}

	/** The schema of the first media type that has one; JSON media types come first. */
	private static Optional<Node> firstSchema(Node content) {
		return content.node()
			.keySet()
			.stream()
			.sorted((a, b) -> Boolean.compare(!isJson(a), !isJson(b)))
			.map(content::child)
			.filter(media -> media.node().containsKey("schema"))
			.map(media -> media.child("schema"))
			.findFirst();
	}

	private static boolean isJson(String mediaType) {
		return mediaType.equals("application/json") || mediaType.endsWith("+json");
	}

	private static String parameterKey(Node parameter) {
		String in = String.valueOf(parameter.node().get("in"));
		String name = String.valueOf(parameter.node().get("name"));
		return in + " " + (in.equals("header") ? name.toLowerCase(Locale.ROOT) : name);
	}

	private void flatten(Node schema, String at, Map<String, String> facts, Deque<String> visiting) {
		String ref = (schema.node().get("$ref") instanceof String value) ? schema.file() + value : null;
		if (ref != null && visiting.contains(ref)) {
			facts.put(at, "recursive");
			return;
		}
		if (ref != null) {
			visiting.push(ref);
		}
		Node resolved = document.resolve(schema);
		Map<String, Object> keywords = resolved.node();
		Node nullable = nullableMember(resolved);
		if (nullable != null) {
			// oneOf or anyOf [X, {type: 'null'}] is how OpenAPI 3.1 writes a nullable X.
			flatten(nullable, at, facts, visiting);
			if (ref != null) {
				visiting.pop();
			}
			return;
		}
		boolean composed = false;
		for (String composition : COMPOSITIONS) {
			List<Node> members = resolved.children(composition);
			if (!members.isEmpty()) {
				composed = true;
				facts.put(at + " " + composition, members.size() + " schemas");
				for (int i = 0; i < members.size(); i++) {
					flatten(members.get(i), at + "<" + composition + " " + i + ">", facts, visiting);
				}
			}
		}
		if (!composed || keywords.containsKey("type") || keywords.containsKey("properties")) {
			facts.put(at, type(resolved));
		}
		if (keywords.get("properties") instanceof Map<?, ?> properties) {
			for (Object name : properties.keySet()) {
				flatten(resolved.child("properties").child((String) name), at + "." + name, facts, visiting);
			}
		}
		if (keywords.get("additionalProperties") instanceof Map<?, ?>) {
			flatten(resolved.child("additionalProperties"), at + ".*", facts, visiting);
		}
		if (keywords.get("items") instanceof Map<?, ?>) {
			flatten(resolved.child("items"), at + "[]", facts, visiting);
		}
		if (ref != null) {
			visiting.pop();
		}
	}

	/** X, if the schema is only {@code oneOf} or {@code anyOf} X and the {@code null} type. */
	private static @Nullable Node nullableMember(Node schema) {
		Map<String, Object> keywords = schema.node();
		if (keywords.containsKey("type") || keywords.containsKey("properties") || keywords.containsKey("allOf")) {
			return null;
		}
		for (String composition : List.of("oneOf", "anyOf")) {
			List<Node> members = schema.children(composition);
			List<Node> others = members.stream().filter(member -> !isNullType(member)).toList();
			if (members.size() == 2 && others.size() == 1) {
				return others.get(0);
			}
		}
		return null;
	}

	private static boolean isNullType(Node schema) {
		return schema.node().size() == 1 && "null".equals(schema.node().get("type"));
	}

	/** The type of a resolved schema, for example {@code string}, {@code string(uuid)} or {@code string enum [A, B]}. */
	private static String type(Node schema) {
		Map<String, Object> keywords = schema.node();
		Set<String> types = new TreeSet<>();
		if (keywords.get("type") instanceof String single) {
			types.add(single);
		}
		else if (keywords.get("type") instanceof List<?> several) {
			several.forEach(type -> types.add(String.valueOf(type)));
		}
		types.remove("null");
		if (types.isEmpty()) {
			types.add(keywords.containsKey("properties") ? "object" : keywords.containsKey("items") ? "array" : "any");
		}
		StringBuilder type = new StringBuilder(String.join("|", types));
		if (keywords.get("format") instanceof String format && COMPARED_FORMATS.contains(format)) {
			type.append('(').append(format).append(')');
		}
		@Nullable Object values = keywords.get("enum");
		if (values instanceof List<?> list) {
			Set<String> sorted = new TreeSet<>();
			list.stream().filter(value -> value != null).forEach(value -> sorted.add(String.valueOf(value)));
			type.append(" enum ").append(sorted);
		}
		return type.toString();
	}

}
