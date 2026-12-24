package com.homeservice.api.administration.versioning;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.core.NamedInterface;

import com.homeservice.api.HomeServiceApiApplication;

/**
 * Versioned configuration is published by the administration module as its {@code versioning}
 * named interface, so the configuration modules can use it, while its implementation stays
 * internal.
 */
class ConfigVersioningModuleTests {

	static final ApplicationModule ADMINISTRATION = ApplicationModules.of(HomeServiceApiApplication.class)
		.getModuleByName("administration")
		.orElseThrow();

	@Test
	void theVersioningApiIsANamedInterfaceOfAdministration() {
		assertThat(ADMINISTRATION.getNamedInterfaces().stream().map(NamedInterface::getName)).contains("versioning");
		assertThat(ADMINISTRATION.isExposed(ConfigVersions.class)).isTrue();
		assertThat(ADMINISTRATION.isExposed(ConfigPromotion.class)).isTrue();
		assertThat(ADMINISTRATION.isExposed(ConfigContent.class)).isTrue();
	}

	@Test
	void itsImplementationIsInternal() throws ClassNotFoundException {
		Class<?> service = Class.forName("com.homeservice.api.administration.versionstore.ConfigVersionService");

		assertThat(ADMINISTRATION.contains(service)).isTrue();
		assertThat(ADMINISTRATION.isExposed(service)).isFalse();
	}

}
