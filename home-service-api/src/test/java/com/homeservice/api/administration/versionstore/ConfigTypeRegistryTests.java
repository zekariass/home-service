package com.homeservice.api.administration.versionstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.administration.versioning.UnknownConfigTypeException;

class ConfigTypeRegistryTests {

	static final ConfigType PRICING = ConfigType.builder("pricing.rule-set", 1)
		.publishApproval(PublishApproval.REQUIRED)
		.build();

	@Test
	void resolvesOnlyTheRegisteredInstance() {
		ConfigTypeRegistry registry = new ConfigTypeRegistry(List.of(PRICING));

		assertThat(registry.resolve(PRICING)).isSameAs(PRICING);
		assertThatExceptionOfType(UnknownConfigTypeException.class)
			.isThrownBy(() -> registry.resolve(ConfigType.builder("pricing.rule-set", 1).build()));
		assertThatExceptionOfType(UnknownConfigTypeException.class)
			.isThrownBy(() -> registry.resolve(ConfigType.builder("pricing.other", 1).build()));
	}

	@Test
	void refusesTwoTypesWithOneName() {
		assertThatIllegalStateException()
			.isThrownBy(() -> new ConfigTypeRegistry(List.of(PRICING, ConfigType.builder("pricing.rule-set", 2).build())))
			.withMessageContaining("pricing.rule-set");
	}

	@Test
	void refusesANameThatDoesNotStartWithAModule() {
		assertThatIllegalStateException()
			.isThrownBy(() -> new ConfigTypeRegistry(List.of(ConfigType.builder("prices.rule-set", 1).build())))
			.withMessageContaining("'prices' is not an application module");
		assertThat(ConfigTypeRegistry.isModule("catalogue")).isTrue();
		assertThat(ConfigTypeRegistry.isModule("versionstore")).isFalse();
	}

}
