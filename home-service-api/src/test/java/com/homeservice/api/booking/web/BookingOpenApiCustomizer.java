package com.homeservice.api.booking.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springdoc.core.customizers.GlobalOperationCustomizer;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;

import com.fasterxml.jackson.annotation.JsonSubTypes;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Discriminator;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;

/**
 * Test-only: describes the booking API's Jackson unions and second success statuses as Jackson
 * and the controllers produce them, for the API contract check (springdoc is a test dependency,
 * so the main code cannot carry its annotations).
 * <ul>
 * <li>A sealed interface with {@link JsonSubTypes} and an existing {@code type} property
 * ({@link ScheduleBody}, {@link RecipientBodies.CustomerView}, {@link RecipientBodies.AdminView})
 * is written as one of its subtypes: a {@code oneOf} of plain objects, each with its own
 * {@code type} value. springdoc writes each subtype as {@code allOf} its parent instead, and the
 * union inline where it is used.</li>
 * <li>A handler marked {@link AlsoAnswers} answers those statuses with the body of its declared
 * one.</li>
 * </ul>
 * OPEN-QUESTION (P1.A1 follow-up): the same rule belongs in the shared contract check once a
 * second module has such unions.
 */
@Component
class BookingOpenApiCustomizer implements GlobalOpenApiCustomizer, GlobalOperationCustomizer {

	private static final String REF = "#/components/schemas/";

	private static final List<Class<?>> UNIONS = List.of(ScheduleBody.class, RecipientBodies.CustomerView.class,
			RecipientBodies.AdminView.class);

	@Override
	public Operation customize(Operation operation, HandlerMethod handlerMethod) {
		AlsoAnswers also = handlerMethod.getMethodAnnotation(AlsoAnswers.class);
		if (also == null || operation.getResponses() == null) {
			return operation;
		}
		ApiResponse declared = operation.getResponses().entrySet().stream()
			.filter(entry -> entry.getKey().startsWith("2"))
			.map(Map.Entry::getValue)
			.findFirst()
			.orElseThrow();
		for (HttpStatus status : also.value()) {
			operation.getResponses().addApiResponse(String.valueOf(status.value()), declared);
		}
		return operation;
	}

	@Override
	@SuppressWarnings({ "rawtypes", "unchecked" })
	public void customise(OpenAPI openApi) {
		if (openApi.getComponents() == null || openApi.getComponents().getSchemas() == null) {
			return;
		}
		Map<String, Schema> schemas = openApi.getComponents().getSchemas();
		for (Class<?> union : UNIONS) {
			String parent = union.getSimpleName();
			if (!schemas.containsKey(parent)) {
				continue;
			}
			JsonSubTypes subTypes = Objects.requireNonNull(union.getAnnotation(JsonSubTypes.class));
			List<String> members = new ArrayList<>();
			for (JsonSubTypes.Type subType : subTypes.value()) {
				String name = subType.value().getSimpleName();
				members.add(REF + name);
				schemas.put(name, plainObject(schemas.get(name), subType.name()));
			}
			Schema oneOf = new Schema();
			members.forEach(member -> oneOf.addOneOfItem(new Schema().$ref(member)));
			oneOf.setDiscriminator(new Discriminator().propertyName("type"));
			schemas.put(parent, oneOf);
			schemas.values().forEach(schema -> useParent(schema, parent, members));
		}
	}

	/** The subtype's own properties, without {@code allOf} its parents, and its {@code type} value. */
	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static Schema plainObject(Schema subtype, String typeName) {
		if (subtype.getAllOf() == null) {
			return subtype;
		}
		Schema plain = new Schema();
		plain.addType("object");
		Map<String, Schema> properties = new LinkedHashMap<>();
		for (Object member : subtype.getAllOf()) {
			Schema part = (Schema) member;
			if (part.get$ref() == null && part.getProperties() != null) {
				properties.putAll(part.getProperties());
			}
		}
		Schema type = new Schema();
		type.addType("string");
		type.setEnum(List.of(typeName));
		properties.put("type", type);
		plain.setProperties(properties);
		plain.setRequired(subtype.getRequired());
		return plain;
	}

	/** Replaces an inline union of the members (with or without null) by the parent. */
	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static void useParent(Schema schema, String parent, List<String> members) {
		if (schema.getProperties() != null) {
			Map<String, Schema> properties = schema.getProperties();
			properties.replaceAll((name, property) -> replaced(property, parent, members));
			properties.values().forEach(property -> useParent(property, parent, members));
		}
		if (schema.getItems() != null) {
			schema.setItems(replaced(schema.getItems(), parent, members));
			useParent(schema.getItems(), parent, members);
		}
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static Schema replaced(Schema schema, String parent, List<String> members) {
		List<Schema> oneOf = schema.getOneOf();
		if (oneOf == null) {
			return schema;
		}
		List<String> refs = oneOf.stream().map(Schema::get$ref).filter(Objects::nonNull).toList();
		boolean withNull = oneOf.stream().anyMatch(member -> member.get$ref() == null && isNull(member));
		if (!Set.copyOf(refs).equals(Set.copyOf(members)) || refs.size() != members.size()
				|| oneOf.size() != members.size() + (withNull ? 1 : 0)) {
			return schema;
		}
		Schema reference = new Schema().$ref(REF + parent);
		if (!withNull) {
			return reference;
		}
		Schema nullable = new Schema();
		nullable.addOneOfItem(reference);
		Schema nullType = new Schema();
		nullType.addType("null");
		nullable.addOneOfItem(nullType);
		return nullable;
	}

	@SuppressWarnings("rawtypes")
	private static boolean isNull(Schema schema) {
		return "null".equals(schema.getType()) || (schema.getTypes() != null && schema.getTypes().contains("null"));
	}

}
