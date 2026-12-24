package com.homeservice.api;

import java.nio.file.Path;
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
 * <li>each parameter, by location and name: its type, whether it is required, and its limits;</li>
 * <li>the request body: whether it is required, its media types, and its schema;</li>
 * <li>each success (2xx) status: with or without a body, and the body's schema.</li>
 * </ul>
 * A schema is flattened into one fact per JSON path, such as {@code response 200 $.items[].code}
 * with the value {@code string}: its type, {@code enum} values, the formats that follow from a Java
 * type ({@code uuid}, {@code date}, {@code date-time}), every property, array items, map values
 * ({@code .*}) and the members of {@code allOf}, {@code oneOf} and {@code anyOf}. Schema names are
 * not compared, so {@code MarketResponse} in the code matches {@code Market} in the contract.
 * <p>
 * <b>Responses</b> must match exactly, including whether each property is guaranteed: present and
 * not null. In the contract that means listed in {@code required} and not nullable. In the code it
 * means not {@code @Nullable}: with {@code documentNullMarked}, every property of the document is
 * taken as required, which holds for records in {@code @NullMarked} packages, because Jackson writes
 * every component, null or not.
 * <p>
 * <b>Requests</b> may be looser in the code than in the contract, never stricter, because a client
 * that follows the contract must be accepted: a parameter or property may be a plain {@code string}
 * where the contract has an {@code enum} or {@code format} (the controller validates it by hand), and
 * may lack a {@code required} flag or a limit ({@code minLength}, {@code maxLength}, {@code minimum},
 * {@code maximum}, {@code pattern}, {@code minItems}, {@code maxItems}) that the contract states. A
 * flag or limit that the code does declare must be the contract's. A property the contract allows to
 * be null must be {@code @Nullable} in the code. Request flags and limits come from Bean Validation
 * annotations ({@code @NotNull}, {@code @NotBlank}, {@code @Size}, {@code @Min}, {@code @Max},
 * {@code @Pattern}), which springdoc reads.
 * <p>
 * <b>Planned operations</b>, marked {@code x-implementation: planned} in the contract, are in the
 * contract before they are implemented (Plan §1.4: the contract merges first, and frontends build
 * against its mock). One that is not implemented is not a difference. One that is implemented is,
 * so that the task implementing it removes the marker; its facts are compared as usual.
 * <p>
 * <b>External JSON Schemas</b> are opaque: where the contract refers to a schema in a file outside
 * the root document's folder ({@code contracts/openapi/}), such as
 * {@code contracts/forms/form-definition.schema.json}, only whether the value is there is compared
 * (in a response, whether it is guaranteed; in a request, its {@code required} and {@code nullable}
 * flags), not its type or what is inside it. Such a schema describes a JSON document the code
 * handles as a tree (a {@code JsonNode}), so springdoc cannot derive its shape; the module's
 * behaviour tests verify real responses against the external schema (for example
 * {@code CatalogueContractIntegrationTest}).
 * <p>
 * Not compared, because springdoc cannot derive them from the code: descriptions, examples, limits
 * and patterns of responses, error (4xx and 5xx) responses, response headers and response media
 * types, integer and number formats ({@code int32}, {@code int64}), and other string formats (such as
 * {@code email} or {@code uri}). Whether an optional response property is left out or sent as null
 * is not distinguished either. The behaviour tests of each module (for example
 * {@code MarketsContractIntegrationTest}) check real responses against the contract.
 * <p>
 * Conventions this relies on: a controller declares a success status other than 200 with
 * {@code @ResponseStatus}; a type that Jackson serialises differently from its fields keeps the
 * Jackson annotations (such as {@code @JsonValue} or {@code @JsonProperty}) that say so; and
 * request limits are Bean Validation annotations.
 */
public final class OpenApiSurface {

	private static final Set<String> COMPARED_FORMATS = Set.of("uuid", "date", "date-time");

	private static final List<String> COMPOSITIONS = List.of("allOf", "oneOf", "anyOf");

	/** Request facts the code may leave out but, when it declares them, must declare as the contract does. */
	private static final List<String> CONSTRAINTS = List.of("required", "minLength", "maxLength", "minimum",
			"maximum", "exclusiveMinimum", "exclusiveMaximum", "pattern", "minItems", "maxItems");

	/** A request fact the code must keep when the contract has it: the client may send null. */
	private static final String NULLABLE = "nullable";

	/** Separates a flag or limit from the fact it qualifies, as in {@code request $.name #maxLength}. */
	private static final String FLAG = " #";

	private static final String MAY_BE_NULL_OR_MISSING = ", may be null or missing";

	private static final String MAY_BE_NULL = ", may be null";

	/** The type of an external JSON Schema, followed by its reference in parentheses. */
	private static final String EXTERNAL = "external JSON Schema";

	private final OpenApiContract document;

	private final boolean documentNullMarked;

	private final SortedMap<String, SortedMap<String, String>> operations = new TreeMap<>();

	private final Set<String> planned = new TreeSet<>();

	private OpenApiSurface(OpenApiContract document, boolean documentNullMarked) {
		this.document = document;
		this.documentNullMarked = documentNullMarked;
	}

	/**
	 * The surface of a hand-written document, such as the contract: a response property is required
	 * only if its schema lists it in {@code required}.
	 * @param ignoredParameters parameters to leave out, as {@code "header x-market"} (location, then
	 * name; header names in lower case), for example those that filters handle for every request
	 */
	public static OpenApiSurface of(OpenApiContract document, Predicate<String> paths, Set<String> ignoredParameters) {
		return of(document, paths, ignoredParameters, false);
	}

	/**
	 * The surface of every operation whose path passes the filter.
	 * @param documentNullMarked whether every response property is required unless it may be null, as
	 * in the document springdoc derives from records in {@code @NullMarked} packages
	 */
	public static OpenApiSurface of(OpenApiContract document, Predicate<String> paths, Set<String> ignoredParameters,
			boolean documentNullMarked) {
		OpenApiSurface surface = new OpenApiSurface(document, documentNullMarked);
		document.pathItems().forEach((path, item) -> {
			if (!paths.test(path)) {
				return;
			}
			for (String method : item.node().keySet()) {
				if (OpenApiContract.HTTP_METHODS.contains(method)) {
					SortedMap<String, String> facts = new TreeMap<>();
					Node operation = item.child(method);
					String name = method.toUpperCase(Locale.ROOT) + " " + path;
					surface.describe(item, operation, ignoredParameters, facts);
					surface.operations.put(name, facts);
					if (OpenApiContract.isPlanned(operation)) {
						surface.planned.add(name);
					}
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

	/** The operations marked {@code x-implementation: planned}. */
	public Set<String> planned() {
		return planned;
	}

	/** The facts of one operation, by name, for example {@code "parameter path code" -> "string"}. */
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
			boolean planned = contract.planned.contains(operation);
			if (!implementation.operations.containsKey(operation)) {
				if (!planned) {
					differences.add(operation + ": in the contract, but not implemented");
				}
				continue;
			}
			if (planned) {
				differences.add(operation + ": implemented, but marked " + OpenApiContract.IMPLEMENTATION + ": "
						+ OpenApiContract.PLANNED + " in the contract (remove the marker)");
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
			List<String> external = new ArrayList<>();
			for (String fact : facts) {
				if (oneSided.stream().anyMatch(parent -> isBelow(fact, parent))) {
					// Already reported with the response, property or item it belongs to.
					continue;
				}
				if (external.stream().anyMatch(parent -> isBelow(fact, parent) && !fact.startsWith(parent + FLAG))) {
					// Inside an external JSON Schema: not compared, only its flags are.
					continue;
				}
				String expected = documented.get(fact);
				String actual = implemented.get(fact);
				if (expected != null && expected.startsWith(EXTERNAL)) {
					external.add(fact);
					if (actual == null) {
						differences.add(operation + ": " + fact + " is in the contract (" + expected + "), but not implemented");
					}
					else if (!guarantee(expected).equals(guarantee(actual))) {
						differences.add(operation + ": " + fact + " is " + expected + " in the contract, but " + actual
								+ " in the implementation");
					}
					continue;
				}
				if (isRequestSide(fact) && looserIsAllowed(fact, expected, actual)) {
					continue;
				}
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

	/** What a fact's value says about presence and null, without the type: "", ", may be null", .... */
	private static String guarantee(String value) {
		if (value.endsWith(MAY_BE_NULL_OR_MISSING)) {
			return MAY_BE_NULL_OR_MISSING;
		}
		return value.endsWith(MAY_BE_NULL) ? MAY_BE_NULL : "";
	}

	private static boolean isRequestSide(String fact) {
		return fact.startsWith("parameter ") || fact.startsWith("request ");
	}

	/** Whether a request fact differs only in the code accepting more than the contract promises. */
	private static boolean looserIsAllowed(String fact, @Nullable String expected, @Nullable String actual) {
		int flag = fact.lastIndexOf(FLAG);
		String keyword = (flag < 0) ? "" : fact.substring(flag + FLAG.length());
		if (CONSTRAINTS.contains(keyword)) {
			return actual == null;
		}
		if (keyword.equals(NULLABLE)) {
			return expected == null;
		}
		// A plain type in the code where the contract adds an enum or a format: validated by hand.
		return expected != null && actual != null && actual.matches("[a-z|]+")
				&& (expected.startsWith(actual + "(") || expected.startsWith(actual + " enum "));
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
			if (ignoredParameters.contains(key)) {
				return;
			}
			String at = "parameter " + key;
			if (parameter.node().containsKey("schema")) {
				Node schema = document.resolve(parameter.child("schema"));
				// An optional parameter is simply left out, so whether it could be null says nothing.
				facts.put(at, type(schema));
				limits(schema, at, facts);
			}
			else {
				facts.put(at, "any");
			}
			if (Boolean.TRUE.equals(parameter.node().get("required"))) {
				facts.put(at + FLAG + "required", "yes");
			}
		});

		if (operation.node().containsKey("requestBody")) {
			Node body = document.resolve(operation.child("requestBody"));
			facts.put("request body", "present");
			if (Boolean.TRUE.equals(body.node().get("required"))) {
				facts.put("request body" + FLAG + "required", "yes");
			}
			if (body.node().containsKey("content")) {
				Node content = body.child("content");
				facts.put("request body media types", String.join(", ", new TreeSet<>(content.node().keySet())));
				firstSchema(content).ifPresent(schema -> flatten(schema, "request $", null, facts, new ArrayDeque<>()));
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
						: Optional.empty();
				facts.put("response " + status, schema.isPresent() ? "with a body" : "no body");
				schema.ifPresent(
						body -> flatten(body, "response " + status + " $", null, facts, new ArrayDeque<>()));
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

	/**
	 * Adds the facts of a schema and everything in it.
	 * @param listedAsRequired for a property, whether its object lists it in {@code required};
	 * {@code null} for anything else (a body, array items, map values)
	 */
	private void flatten(Node schema, String at, @Nullable Boolean listedAsRequired, Map<String, String> facts,
			Deque<String> visiting) {
		boolean request = at.startsWith("request ");
		String external = externalReference(schema);
		if (external != null) {
			facts.put(at, describeNode(EXTERNAL + " (" + external + ")", false, listedAsRequired, request, at, facts));
			return;
		}
		String ref = (schema.node().get("$ref") instanceof String value) ? schema.file() + value : null;
		if (ref != null && visiting.contains(ref)) {
			facts.put(at, describeNode("recursive", false, listedAsRequired, request, at, facts));
			return;
		}
		if (ref != null) {
			visiting.push(ref);
		}
		try {
			Node resolved = document.resolve(schema);
			Node nullable = nullableMember(resolved);
			if (nullable != null) {
				// oneOf or anyOf [X, {type: 'null'}] is how OpenAPI 3.1 writes a nullable X.
				flattenNullable(nullable, at, listedAsRequired, facts, visiting);
				return;
			}
			flattenResolved(resolved, at, listedAsRequired, false, facts, visiting);
		}
		finally {
			if (ref != null) {
				visiting.pop();
			}
		}
	}

	/**
	 * The reference of a schema that is a {@code $ref} into a file outside the root document's
	 * folder, an external JSON Schema; {@code null} for any other schema.
	 */
	private @Nullable String externalReference(Node schema) {
		if (!(schema.node().get("$ref") instanceof String ref)) {
			return null;
		}
		int hash = ref.indexOf('#');
		String file = (hash < 0) ? ref : ref.substring(0, hash);
		if (file.isEmpty()) {
			return null;
		}
		Path target = schema.file().resolveSibling(file).normalize();
		return target.startsWith(document.root().getParent()) ? null : ref;
	}

	/** Flattens X of a nullable union, marking its own fact as nullable. */
	private void flattenNullable(Node member, String at, @Nullable Boolean listedAsRequired, Map<String, String> facts,
			Deque<String> visiting) {
		boolean request = at.startsWith("request ");
		String external = externalReference(member);
		if (external != null) {
			facts.put(at, describeNode(EXTERNAL + " (" + external + ")", true, listedAsRequired, request, at, facts));
			return;
		}
		String ref = (member.node().get("$ref") instanceof String value) ? member.file() + value : null;
		if (ref != null && visiting.contains(ref)) {
			facts.put(at, describeNode("recursive", true, listedAsRequired, request, at, facts));
			return;
		}
		if (ref != null) {
			visiting.push(ref);
		}
		try {
			flattenResolved(document.resolve(member), at, listedAsRequired, true, facts, visiting);
		}
		finally {
			if (ref != null) {
				visiting.pop();
			}
		}
	}

	private void flattenResolved(Node resolved, String at, @Nullable Boolean listedAsRequired, boolean nullable,
			Map<String, String> facts, Deque<String> visiting) {
		boolean request = at.startsWith("request ");
		Map<String, Object> keywords = resolved.node();
		boolean composed = false;
		for (String composition : COMPOSITIONS) {
			List<Node> members = resolved.children(composition);
			if (!members.isEmpty()) {
				composed = true;
				facts.put(at + " " + composition, members.size() + " schemas");
				for (int i = 0; i < members.size(); i++) {
					flatten(members.get(i), at + "<" + composition + " " + i + ">", null, facts, visiting);
				}
			}
		}
		if (!composed || keywords.containsKey("type") || keywords.containsKey("properties")) {
			facts.put(at, describeNode(type(resolved), nullable || isNullable(resolved), listedAsRequired, request, at,
					facts));
		}
		if (request) {
			limits(resolved, at, facts);
		}
		Set<String> required = new TreeSet<>();
		if (keywords.get("required") instanceof List<?> names) {
			names.forEach(name -> required.add(String.valueOf(name)));
		}
		if (keywords.get("properties") instanceof Map<?, ?> properties) {
			for (Object name : properties.keySet()) {
				flatten(resolved.child("properties").child((String) name), at + "." + name,
						required.contains(String.valueOf(name)), facts, visiting);
			}
		}
		if (keywords.get("additionalProperties") instanceof Map<?, ?>) {
			flatten(resolved.child("additionalProperties"), at + ".*", null, facts, visiting);
		}
		if (keywords.get("items") instanceof Map<?, ?>) {
			flatten(resolved.child("items"), at + "[]", null, facts, visiting);
		}
	}

	/**
	 * The value of a schema's own fact. In a response it says whether the value is guaranteed; in a
	 * request, nullability and {@code required} are facts of their own, so the code may be looser.
	 */
	private String describeNode(String type, boolean nullable, @Nullable Boolean listedAsRequired, boolean request,
			String at, Map<String, String> facts) {
		if (request) {
			if (nullable) {
				facts.put(at + FLAG + NULLABLE, "yes");
			}
			if (Boolean.TRUE.equals(listedAsRequired)) {
				facts.put(at + FLAG + "required", "yes");
			}
			return type;
		}
		if (listedAsRequired != null) {
			boolean required = listedAsRequired || documentNullMarked;
			return (required && !nullable) ? type : type + MAY_BE_NULL_OR_MISSING;
		}
		return nullable ? type + MAY_BE_NULL : type;
	}

	/** The request limits a schema states. A minimum length or item count of 0 limits nothing. */
	private static void limits(Node schema, String at, Map<String, String> facts) {
		for (String limit : CONSTRAINTS) {
			if (limit.equals("required")) {
				continue;
			}
			Object value = schema.node().get(limit);
			if (value == null || ((limit.equals("minLength") || limit.equals("minItems")) && isZero(value))) {
				continue;
			}
			facts.put(at + FLAG + limit, (value instanceof Number number) ? number(number) : String.valueOf(value));
		}
	}

	private static boolean isZero(Object value) {
		return value instanceof Number number && number.doubleValue() == 0;
	}

	/** 10, 10.0 and 1E1 are the same limit. */
	private static String number(Number number) {
		return new java.math.BigDecimal(number.toString()).stripTrailingZeros().toPlainString();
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

	/** Whether a resolved schema allows null: the {@code "null"} type, or OpenAPI 3.0's {@code nullable}. */
	private static boolean isNullable(Node schema) {
		Object type = schema.node().get("type");
		return Boolean.TRUE.equals(schema.node().get("nullable"))
				|| (type instanceof List<?> types && types.contains("null"));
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
		if (keywords.get("enum") instanceof List<?> list) {
			Set<String> sorted = new TreeSet<>();
			list.stream().filter(value -> value != null).forEach(value -> sorted.add(String.valueOf(value)));
			type.append(" enum ").append(sorted);
		}
		return type.toString();
	}

}
