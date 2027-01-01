package com.homeservice.api.markets.web;

import java.util.List;

import com.homeservice.api.markets.PhoneSettings;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DatabindException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The content of a settings draft is read strictly, whatever the application's mapper allows: a
 * property the section does not have (a secret value, for example), a missing property or a null
 * list element is refused.
 */
class SettingsContentDeserializerTests {

	/** Like the application's mapper, which ignores unknown properties. */
	private static final JsonMapper LENIENT = JsonMapper.builder()
		.disable(tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
		.build();

	@Test
	void readsTheSectionsContent() {
		MarketSettingsRequests.AdminMarketSettingsDraftInput input = read("""
				{"content": {"section": "phone", "numberingRegions": ["ET"]}}""");
		assertThat(input.content()).isEqualTo(new PhoneSettings("phone", List.of("ET")));
	}

	@Test
	void refusesAPropertyTheSectionDoesNotHave() {
		assertThatThrownBy(() -> read("""
				{"content": {"section": "phone", "numberingRegions": ["ET"], "secret": "value"}}"""))
			.isInstanceOf(DatabindException.class);
	}

	@Test
	void refusesAMissingPropertyAndANullElement() {
		assertThatThrownBy(() -> read("""
				{"content": {"section": "phone"}}""")).isInstanceOf(DatabindException.class);
		assertThatThrownBy(() -> read("""
				{"content": {"section": "phone", "numberingRegions": ["ET", null]}}"""))
			.isInstanceOf(DatabindException.class);
	}

	private static MarketSettingsRequests.AdminMarketSettingsDraftInput read(String json) {
		return LENIENT.readValue(json, MarketSettingsRequests.AdminMarketSettingsDraftInput.class);
	}

}
