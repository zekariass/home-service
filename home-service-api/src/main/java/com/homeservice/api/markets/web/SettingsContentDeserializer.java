package com.homeservice.api.markets.web;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.List;

import com.homeservice.api.markets.MarketSettingsContent;
import org.jspecify.annotations.Nullable;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.jsontype.TypeDeserializer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a settings section's content strictly (markets.yaml: every object of the content has
 * {@code additionalProperties: false}): a property the section does not have, a missing or null
 * required property, a null list element, a value of the wrong type or an unknown enumerated value
 * is 400, so nothing the contract does not describe, a secret value included, can enter a version.
 * The application's own mapper ignores unknown properties, so the content has its own.
 */
class SettingsContentDeserializer extends ValueDeserializer<MarketSettingsContent> {

	private static final JsonMapper STRICT = JsonMapper.builder()
		.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
		.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
		.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
		.build();

	@Override
	public MarketSettingsContent deserialize(JsonParser parser, DeserializationContext context) {
		JsonNode tree = context.readTree(parser);
		MarketSettingsContent content;
		try {
			content = STRICT.treeToValue(tree, MarketSettingsContent.class);
			requirePresent(content);
		}
		catch (RuntimeException ex) {
			throw MismatchedInputException.from(parser, MarketSettingsContent.class,
					"The settings content does not match its schema");
		}
		return content;
	}

	/**
	 * The content's type is polymorphic ({@code section}), so Jackson would otherwise resolve the
	 * member itself with the application's mapper and never call {@link #deserialize}.
	 */
	@Override
	public Object deserializeWithType(JsonParser parser, DeserializationContext context,
			TypeDeserializer typeDeserializer) {
		return deserialize(parser, context);
	}

	/** Every component of every record that is not {@code @Nullable} is present, and no list holds null. */
	static void requirePresent(@Nullable Object value) {
		if (value instanceof Record record) {
			for (RecordComponent component : record.getClass().getRecordComponents()) {
				Object item = read(component, record);
				if (item == null) {
					if (!component.getAnnotatedType().isAnnotationPresent(Nullable.class)) {
						throw new IllegalArgumentException("Missing " + component.getName());
					}
				}
				else {
					requirePresent(item);
				}
			}
		}
		else if (value instanceof List<?> list) {
			for (Object item : list) {
				if (item == null) {
					throw new IllegalArgumentException("A list holds null");
				}
				requirePresent(item);
			}
		}
	}

	private static @Nullable Object read(RecordComponent component, Record record) {
		try {
			return component.getAccessor().invoke(record);
		}
		catch (IllegalAccessException | InvocationTargetException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
