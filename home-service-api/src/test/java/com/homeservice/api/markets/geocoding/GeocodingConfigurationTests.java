package com.homeservice.api.markets.geocoding;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import com.homeservice.api.markets.Geocoder;

/**
 * The fake geocoder is chosen by property, which only the local and test profiles of
 * application.yaml set; without a provider (staging and prod until decision D4) the API refuses
 * to start.
 */
class GeocodingConfigurationTests {

	private final ApplicationContextRunner runner = new ApplicationContextRunner()
		.withUserConfiguration(GeocodingConfiguration.class);

	@Test
	void theFakeIsUsedWhenThePropertyAsksForIt() {
		runner.withPropertyValues("home-service.markets.geocoding.provider=fake")
			.run(context -> assertThat(context).hasSingleBean(Geocoder.class).getBean(Geocoder.class)
				.isInstanceOf(FakeGeocoder.class));
	}

	@Test
	void withoutAProviderTheApplicationDoesNotStart() {
		runner.run(context -> assertThat(context).hasFailed()
			.getFailure()
			.hasMessageContaining("No geocoding provider is configured"));
		runner.withPropertyValues("home-service.markets.geocoding.provider=google")
			.run(context -> assertThat(context).hasFailed());
	}

	@ParameterizedTest
	@ValueSource(strings = { "local", "test" })
	void localAndTestUseTheFake(String profile) {
		runner.withInitializer(new ConfigDataApplicationContextInitializer())
			.withPropertyValues("spring.profiles.active=" + profile)
			.run(context -> assertThat(context).hasSingleBean(Geocoder.class));
	}

	@ParameterizedTest
	@ValueSource(strings = { "staging", "prod" })
	void stagingAndProdRefuseToStartUntilARealProviderExists(String profile) {
		runner.withInitializer(new ConfigDataApplicationContextInitializer())
			.withPropertyValues("spring.profiles.active=" + profile)
			.run(context -> assertThat(context).hasFailed());
	}

}
