package com.homeservice.api.booking.persistence;

import java.util.ArrayList;
import java.util.List;

import com.homeservice.api.booking.ScopeItem;
import com.homeservice.api.catalogue.CatalogueName;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Scope items as {@code [{"code", "names": [{"language", "name", "needsReview"}]}]}. */
@Converter
class ScopeItemsConverter implements AttributeConverter<List<ScopeItem>, String> {

	@Override
	public String convertToDatabaseColumn(List<ScopeItem> items) {
		ArrayNode json = BookingJson.MAPPER.createArrayNode();
		for (ScopeItem item : items) {
			ObjectNode node = json.addObject();
			node.put("code", item.code());
			ArrayNode names = node.putArray("names");
			for (CatalogueName name : item.names()) {
				names.addObject().put("language", name.language()).put("name", name.name())
					.put("needsReview", name.needsReview());
			}
		}
		return BookingJson.MAPPER.writeValueAsString(json);
	}

	@Override
	public List<ScopeItem> convertToEntityAttribute(String column) {
		List<ScopeItem> items = new ArrayList<>();
		for (JsonNode node : BookingJson.MAPPER.readTree(column)) {
			List<CatalogueName> names = new ArrayList<>();
			for (JsonNode name : node.get("names")) {
				names.add(new CatalogueName(name.get("language").asString(), name.get("name").asString(),
						name.get("needsReview").asBoolean()));
			}
			items.add(new ScopeItem(node.get("code").asString(), names));
		}
		return List.copyOf(items);
	}

}
