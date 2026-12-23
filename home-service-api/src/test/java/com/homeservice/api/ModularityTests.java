package com.homeservice.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.core.NamedInterface;

import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.persistence.CityEntity;

/**
 * The module boundary test (Design §15.2, AGENTS.md section 6). {@code verify()} fails the build
 * when a module uses another module's internal types (anything outside its base package and its
 * named interfaces) or when modules depend on each other in a cycle.
 */
class ModularityTests {

	static final ApplicationModules modules = ApplicationModules.of(HomeServiceApiApplication.class);

	@Test
	void moduleBoundariesAreRespected() {
		modules.verify();
	}

	@Test
	void everyModuleListedInAgentsMdExists() {
		assertThat(modules.stream().map(ApplicationModule::getIdentifier).map(Object::toString))
			.containsExactlyInAnyOrder("shared", "identity", "markets", "customer", "provider", "training",
					"catalogue", "pricing", "scheduling", "booking", "assignment", "fulfilment", "billing",
					"ledger", "promotions", "support", "communications", "administration");
	}

	@Test
	void sharedIsASharedModule() {
		assertThat(modules.getSharedModules()).extracting(module -> module.getIdentifier().toString())
			.containsExactly("shared");
	}

	@Test
	void theSharedKernelIsPublishedAsNamedInterfaces() {
		ApplicationModule shared = modules.getModuleByName("shared").orElseThrow();

		assertThat(shared.getNamedInterfaces().stream().map(NamedInterface::getName))
			.contains("money", "id", "time", "market", "persistence", "reference")
			.doesNotContain("web");
	}

	@Test
	void theMarketsModuleKeepsItsEntitiesAndControllersInternal() {
		ApplicationModule markets = modules.getModuleByName("markets").orElseThrow();

		assertThat(markets.getNamedInterfaces().stream().map(NamedInterface::getName)).containsOnly("<<UNNAMED>>");
		assertThat(markets.isExposed(MarketService.class)).isTrue();
		assertThat(markets.isExposed(CityEntity.class)).isFalse();
	}

}
