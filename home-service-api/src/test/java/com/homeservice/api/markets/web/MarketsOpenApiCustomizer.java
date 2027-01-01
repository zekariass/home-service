package com.homeservice.api.markets.web;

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

import com.homeservice.api.markets.MarketSettingsContent;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.Discriminator;
import io.swagger.v3.oas.models.media.Schema;

/**
 * Test-only: describes the go-live decision (markets.yaml AdminGoLiveDecision) and a zone's boundary
 * (GeoJsonPolygon or GeoJsonMultiPolygon), Jackson unions
 * ({@link MarketSetupRequests.AdminGoLiveDecisionInput}, {@link MarketSetupRequests.BoundaryInput}), as
 * Jackson reads them, for the API contract check: a {@code oneOf} of plain objects, each with its own
 * discriminator value. A copy of assignment's {@code AssignmentOpenApiCustomizer} (springdoc is a test
 * dependency, so the main code cannot carry its annotations).
 */
@Component
class MarketsOpenApiCustomizer implements GlobalOpenApiCustomizer {

	private static final String REF = "#/components/schemas/";

	private static final List<Class<?>> UNIONS = List.of(MarketSetupRequests.AdminGoLiveDecisionInput.class,
			MarketSetupRequests.BoundaryInput.class);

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
		}
		settingsContent(schemas);
	}

	@SuppressWarnings({ "rawtypes", "unchecked" })
	private static void settingsContent(Map<String, Schema> schemas) {
		Class<?> union = MarketSettingsContent.class;
		String parent = union.getSimpleName();
		if (!schemas.containsKey(parent)) {
			return;
		}
		JsonSubTypes subTypes = Objects.requireNonNull(union.getAnnotation(JsonSubTypes.class));
		JsonTypeInfo typeInfo = Objects.requireNonNull(union.getAnnotation(JsonTypeInfo.class));
		String property = typeInfo.property();
		List<String> members = new ArrayList<>();
		List<String> named = new ArrayList<>();
		for (JsonSubTypes.Type subType : subTypes.value()) {
			String name = subType.value().getSimpleName();
			List<String> names = (subType.names().length > 0) ? List.of(subType.names()) : List.of(subType.name());
			named.addAll(names);
			members.add(REF + name);
			Schema member = plainObject(schemas.get(name), property, names.getFirst());
			((Schema) member.getProperties().get(property)).setEnum(new ArrayList<>(names));
			schemas.put(name, member);
		}
		String fallback = typeInfo.defaultImpl().getSimpleName();
		members.add(REF + fallback);
		// springdoc lists only the @JsonSubTypes members, not the default type, so it is described here.
		Schema module = new Schema();
		module.addType("object");
		module.setProperties(new LinkedHashMap<>());
		module.setRequired(new ArrayList<>(List.of(property, "values")));
		Schema code = new Schema();
		code.addType("string");
		code.setPattern("^[a-z][a-z0-9-]{1,39}$");
		Schema own = new Schema();
		own.setEnum(new ArrayList<>(named));
		Schema notOwn = new Schema();
		notOwn.setNot(own);
		Schema section = new Schema();
		section.addAllOfItem(code);
		section.addAllOfItem(notOwn);
		module.getProperties().put(property, section);
		module.getProperties().put("values", openObject());
		schemas.put(fallback, module);
		Schema oneOf = new Schema();
		members.forEach(member -> oneOf.addOneOfItem(new Schema().$ref(member)));
		schemas.put(parent, oneOf);
		// springdoc writes the content as an inline oneOf of the @JsonSubTypes members only.
		List<String> listed = members.subList(0, members.size() - 1);
		schemas.values().forEach(schema -> useParent(schema, parent, listed));
		Schema sectionResponse = schemas.get("AdminMarketSettingsSectionResponse");
		if (sectionResponse != null && sectionResponse.getProperties() != null
				&& sectionResponse.getProperties().containsKey("contentSchema")) {
			Schema contentSchema = openObject();
			contentSchema.addType("null");
			sectionResponse.getProperties().put("contentSchema", contentSchema);
		}
	}

	/** {@code type: object, additionalProperties: true}: any object, as the contract writes it. */
	@SuppressWarnings("rawtypes")
	private static Schema openObject() {
		Schema open = new Schema();
		open.addType("object");
		open.setAdditionalProperties(Boolean.TRUE);
		return open;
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
