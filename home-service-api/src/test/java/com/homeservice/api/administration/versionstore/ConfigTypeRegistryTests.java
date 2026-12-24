package com.homeservice.api.administration.versionstore;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.ConfigType.PublishApproval;
import com.homeservice.api.administration.versioning.UnknownConfigTypeException;
import com.homeservice.api.administration.versionstore.ConfigTypeRegistry.Registration;

class ConfigTypeRegistryTests {

	static final ConfigType PRICING = ConfigType.builder("pricing.rule-set", 1)
		.publishApproval(PublishApproval.REQUIRED)
		.build();

	static final String PRICING_CONFIGURATION = "com.homeservice.api.pricing.PricingConfiguration";

	@Test
	void resolvesOnlyTheRegisteredInstance() {
		ConfigTypeRegistry registry = new ConfigTypeRegistry(List.of(new Registration(PRICING, PRICING_CONFIGURATION)));

		assertThat(registry.resolve(PRICING)).isSameAs(PRICING);
		assertThatExceptionOfType(UnknownConfigTypeException.class)
			.isThrownBy(() -> registry.resolve(ConfigType.builder("pricing.rule-set", 1).build()));
		assertThatExceptionOfType(UnknownConfigTypeException.class)
			.isThrownBy(() -> registry.resolve(ConfigType.builder("pricing.other", 1).build()));
	}

	@Test
	void refusesTwoTypesWithOneName() {
		List<Registration> twice = List.of(new Registration(PRICING, PRICING_CONFIGURATION),
				new Registration(ConfigType.builder("pricing.rule-set", 2).build(), PRICING_CONFIGURATION));

		assertThatIllegalStateException().isThrownBy(() -> new ConfigTypeRegistry(twice))
			.withMessageContaining("pricing.rule-set");
	}

	@Test
	void refusesANameThatDoesNotStartWithAModule() {
		List<Registration> prices = List.of(
				new Registration(ConfigType.builder("prices.rule-set", 1).build(), "com.homeservice.api.prices.X"));

		assertThatIllegalStateException().isThrownBy(() -> new ConfigTypeRegistry(prices))
			.withMessageContaining("'prices' is not an application module");
		assertThat(ConfigTypeRegistry.isModule("catalogue")).isTrue();
		assertThat(ConfigTypeRegistry.isModule("versionstore")).isFalse();
	}

	@Test
	void refusesATypeRegisteredOutsideItsModule() {
		List<Registration> byCatalogue = List.of(
				new Registration(PRICING, "com.homeservice.api.catalogue.CatalogueConfiguration"));
		List<Registration> byLookalike = List.of(
				new Registration(PRICING, "com.homeservice.api.pricingtools.Configuration"));
		List<Registration> unknown = List.of(new Registration(PRICING, null));

		assertThatIllegalStateException().isThrownBy(() -> new ConfigTypeRegistry(byCatalogue))
			.withMessageContaining("must be registered by an @Bean method of the pricing module")
			.withMessageContaining("com.homeservice.api.catalogue.CatalogueConfiguration");
		assertThatIllegalStateException().isThrownBy(() -> new ConfigTypeRegistry(byLookalike));
		assertThatIllegalStateException().isThrownBy(() -> new ConfigTypeRegistry(unknown))
			.withMessageContaining("without a known factory method");
	}

	@Test
	void findsTheModuleOfEachBeanFromItsFactoryMethod() {
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
				AdministrationTypes.class)) {
			ConfigType registered = context.getBean(ConfigType.class);

			assertThat(ConfigTypeRegistry.of(context.getBeanFactory()).resolve(registered)).isSameAs(registered);
		}
		// This class is in the administration module, so it cannot register a pricing type.
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(
				ForeignTypes.class)) {
			assertThatIllegalStateException().isThrownBy(() -> ConfigTypeRegistry.of(context.getBeanFactory()))
				.withMessageContaining(ForeignTypes.class.getName());
		}
		// A bean with no factory method does not say where it came from.
		try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
			context.registerBean("supplied", ConfigType.class,
					() -> ConfigType.builder("administration.supplied", 1).build());
			context.refresh();

			assertThatIllegalStateException().isThrownBy(() -> ConfigTypeRegistry.of(context.getBeanFactory()))
				.withMessageContaining("without a known factory method");
		}
	}

	@Configuration(proxyBeanMethods = false)
	static class AdministrationTypes {

		@Bean
		ConfigType registryTestType() {
			return ConfigType.builder("administration.registry-test", 1).build();
		}

	}

	@Configuration(proxyBeanMethods = false)
	static class ForeignTypes {

		@Bean
		ConfigType foreignType() {
			return ConfigType.builder("pricing.registry-test", 1).build();
		}

	}

}
