package com.homeservice.api.booking.persistence;

import java.util.ArrayList;
import java.util.List;

import com.homeservice.api.booking.PolicyRef;
import com.homeservice.api.scheduling.policy.PolicyKind;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;

/** Policy versions as {@code [{"kind", "key", "version", "contentHash"}]}. */
@Converter
class PoliciesConverter implements AttributeConverter<List<PolicyRef>, String> {

	@Override
	public String convertToDatabaseColumn(List<PolicyRef> policies) {
		ArrayNode json = BookingJson.MAPPER.createArrayNode();
		for (PolicyRef policy : policies) {
			json.addObject().put("kind", policy.kind().name()).put("key", policy.key()).put("version", policy.version())
				.put("contentHash", policy.contentHash());
		}
		return BookingJson.MAPPER.writeValueAsString(json);
	}

	@Override
	public List<PolicyRef> convertToEntityAttribute(String column) {
		List<PolicyRef> policies = new ArrayList<>();
		for (JsonNode node : BookingJson.MAPPER.readTree(column)) {
			policies.add(new PolicyRef(PolicyKind.valueOf(node.get("kind").asString()), node.get("key").asString(),
					node.get("version").asInt(), node.get("contentHash").asString()));
		}
		return List.copyOf(policies);
	}

}
