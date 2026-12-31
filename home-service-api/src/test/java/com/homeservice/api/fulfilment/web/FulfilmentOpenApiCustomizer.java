package com.homeservice.api.fulfilment.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springdoc.core.customizers.GlobalOpenApiCustomizer;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Discriminator;
import io.swagger.v3.oas.models.media.Schema;

/**
 * Test-only: describes the fulfilment API's Jackson union (the provider's check-in by {@code method},
 * {@link FulfilmentRequests.CheckInInput}) as Jackson reads it, for the API contract check: a
 * {@code oneOf} of plain objects, each with its own discriminator value, in the declared order (also in
 * the request body, where springdoc writes the members in name order). A copy of assignment's
 * {@code AssignmentOpenApiCustomizer} (springdoc is a test dependency, so the main code cannot carry
 * its annotations).
 * OPEN-QUESTION (P1.A1 follow-up): the same rule belongs in the shared contract check.
 */
@Component
class FulfilmentOpenApiCustomizer implements GlobalOpenApiCustomizer {

	private static final String REF = "#/components/schemas/";

	private static final List<Class<?>> UNIONS = List.of(FulfilmentRequests.CheckInInput.class);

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
			String property = Objects.requireNonNull(union.getAnnotation(JsonTypeInfo.class)).property();
			List<String> members = new ArrayList<>();
			for (JsonSubTypes.Type subType : subTypes.value()) {
				String name = subType.value().getSimpleName();
				members.add(REF + name);
				schemas.put(name, plainObject(schemas.get(name), property, subType.name()));
			}
			Schema oneOf = new Schema();
			members.forEach(member -> oneOf.addOneOfItem(new Schema().$ref(member)));
			oneOf.setDiscriminator(new Discriminator().propertyName(property));
			schemas.put(parent, oneOf);
			schemas.values().forEach(schema -> useParent(schema, parent, members));
			useParentInRequestBodies(openApi, parent, members);
		}
	}

	/**
	 * Replaces the union springdoc writes inline in a request body (its members in name order) by the
	 * parent, whose members are in the declared order, as the contract lists them.
	 */
	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static void useParentInRequestBodies(OpenAPI openApi, String parent, List<String> members) {
		if (openApi.getPaths() == null) {
			return;
		}
		openApi.getPaths().values().forEach(item -> item.readOperations().forEach(operation -> {
			if (operation.getRequestBody() == null || operation.getRequestBody().getContent() == null) {
				return;
			}
			operation.getRequestBody().getContent().values().forEach(media -> {
				if (media.getSchema() != null) {
					media.setSchema(replaced(media.getSchema(), parent, members));
				}
			});
		}));
	}

	/** The subtype's own properties, without {@code allOf} its parents, and its discriminator value. */
	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static Schema plainObject(Schema subtype, String property, String typeName) {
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
		properties.put(property, type);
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
