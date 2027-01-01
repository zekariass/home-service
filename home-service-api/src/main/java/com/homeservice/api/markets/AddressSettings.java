package com.homeservice.api.markets;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The {@code address} section (markets.yaml AddressSettingsContent): the address fields in display
 * order. {@code maxLength} is set for TEXT fields only.
 */
public record AddressSettings(String section, List<AddressFieldSetting> fields) implements MarketSettingsContent {

	/** AdminAddressField. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record AddressFieldSetting(String key, AddressInputType inputType, Boolean required, @Nullable Integer maxLength,
			List<SettingsText> labels) {

	}

}
