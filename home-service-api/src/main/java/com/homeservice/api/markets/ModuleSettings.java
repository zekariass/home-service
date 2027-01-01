package com.homeservice.api.markets;

import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * A module section (markets.yaml ModuleSettingsContent): {@code values}, validated by the module
 * that registers the section. No module registers one yet (Follow-ups: the registration SPI), so
 * every module section's code is answered with 404; this type only completes the content's union.
 */
public record ModuleSettings(String section, Map<String, @Nullable Object> values) implements MarketSettingsContent {

	public ModuleSettings {
		values = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(values));
	}

}
