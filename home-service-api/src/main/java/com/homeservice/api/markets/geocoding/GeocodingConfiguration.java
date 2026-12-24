package com.homeservice.api.markets.geocoding;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.markets.Geocoder;

/**
 * Chooses the {@link Geocoder} adapter with {@code home-service.markets.geocoding.provider}.
 * <p>
 * Only {@code fake} exists, and only the local and test profiles set it. Any other value, or none
 * (staging and production today), stops the API at start-up with a clear message, rather than
 * running without geocoding.
 * <p>
 * OPEN-QUESTION (P0.13 PR, "geocoding"; decision D4): the real provider's adapter and its value
 * are added once D4 is decided.
 */
@Configuration(proxyBeanMethods = false)
class GeocodingConfiguration {

	static final String PROVIDER_PROPERTY = "home-service.markets.geocoding.provider";

	@Bean
	@ConditionalOnProperty(name = PROVIDER_PROPERTY, havingValue = "fake")
	Geocoder fakeGeocoder() {
		return new FakeGeocoder();
	}

	@Bean
	SmartInitializingSingleton geocoderIsConfigured(ObjectProvider<Geocoder> geocoders) {
		return () -> {
			if (geocoders.getIfAvailable() == null) {
				throw new IllegalStateException("No geocoding provider is configured: set " + PROVIDER_PROPERTY
						+ ". Only 'fake' exists until the maps and geocoding provider is chosen (decision D4).");
			}
		};
	}

}
