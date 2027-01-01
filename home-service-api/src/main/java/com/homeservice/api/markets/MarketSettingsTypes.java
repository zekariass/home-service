package com.homeservice.api.markets;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import com.homeservice.api.administration.versioning.ConfigType;
import org.springframework.stereotype.Component;

/**
 * The registered {@link ConfigType} bean of each {@link MarketSettingsSection}
 * ({@link MarketSetupConfiguration}): {@code ConfigVersions} accepts only the registered instance.
 */
@Component
class MarketSettingsTypes {

	private final Map<MarketSettingsSection, ConfigType> types = new EnumMap<>(MarketSettingsSection.class);

	MarketSettingsTypes(List<ConfigType> registered) {
		for (MarketSettingsSection section : MarketSettingsSection.values()) {
			ConfigType type = registered.stream()
				.filter(candidate -> candidate.name().equals(section.typeName()))
				.findFirst()
				.orElseThrow(() -> new IllegalStateException("No config type is registered for " + section.typeName()));
			this.types.put(section, type);
		}
	}

	ConfigType of(MarketSettingsSection section) {
		return this.types.get(section);
	}

}
