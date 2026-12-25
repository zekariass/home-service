package com.homeservice.api.provider;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

/**
 * OPEN-QUESTION Q27: vetting processing is off unless configured, and only the local and test
 * profiles configure it.
 */
class ProviderPropertiesTests {

	static final String PROPERTY = "home-service.provider.vetting-processing-enabled";

	@Test
	void vettingProcessingIsOffUnlessConfigured() {
		ProviderProperties properties = new Binder(new MapConfigurationPropertySource())
			.bindOrCreate("home-service.provider", ProviderProperties.class);

		assertThat(properties.vettingProcessingEnabled()).isFalse();
		assertThat(new VettingProcessing(properties).enabled()).isFalse();
	}

	@Test
	void theSwitchFollowsTheConfiguredValue() {
		ProviderProperties properties = new Binder(new MapConfigurationPropertySource(Map.of(PROPERTY, "true")))
			.bindOrCreate("home-service.provider", ProviderProperties.class);

		assertThat(properties.vettingProcessingEnabled()).isTrue();
	}

	@Test
	void onlyTheLocalAndTestProfilesTurnItOn() throws IOException {
		List<PropertySource<?>> documents = new YamlPropertySourceLoader().load("application",
				new ClassPathResource("application.yaml"));

		assertThat(documents).filteredOn(document -> document.containsProperty(PROPERTY))
			.isNotEmpty()
			.allSatisfy(document -> assertThat(String.valueOf(document.getProperty("spring.config.activate.on-profile")))
				.isIn("local", "test"));
	}

}
