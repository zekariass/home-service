package com.homeservice.api.markets;

import java.util.List;

import com.homeservice.api.administration.versioning.ConfigType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The markets module's settings sections as versioned configuration (markets.yaml, SETTINGS
 * SECTIONS AND VERSIONS): config type {@code markets.<section>}, key {@value #KEY}, one history per
 * market. This slice registers {@code general}; the other sections follow with their operations.
 * Publication needs no approval from the framework: whether a section needs maker-checker depends
 * on the market's status (Q4), which the markets module decides.
 */
@Configuration(proxyBeanMethods = false)
class MarketSetupConfiguration {

	static final String GENERAL_TYPE = "markets." + GeneralSettings.SECTION;

	static final String GENERAL_TYPE_BEAN = "marketsGeneralConfigType";

	static final String KEY = "default";

	@Bean(GENERAL_TYPE_BEAN)
	ConfigType marketsGeneralConfigType(GeneralSettingsRules rules) {
		return ConfigType.builder(GENERAL_TYPE, 1).validator(content -> {
			GeneralSettings general;
			try {
				general = content.read(GeneralSettings.class);
			}
			catch (RuntimeException ex) {
				return List.of("the content is not a general section");
			}
			return rules.problems(general, "").stream().map(error -> error.pointer() + " " + error.code()).toList();
		}).build();
	}

}
