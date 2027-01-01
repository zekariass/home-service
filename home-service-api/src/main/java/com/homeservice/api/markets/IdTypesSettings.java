package com.homeservice.api.markets;

import java.util.List;

/** The {@code id-types} section (markets.yaml IdTypesSettingsContent), in display order. */
public record IdTypesSettings(String section, List<IdTypeSetting> types) implements MarketSettingsContent {

	/** AdminIdType. */
	public record IdTypeSetting(String code, List<SettingsText> names, Boolean active) {

	}

}
