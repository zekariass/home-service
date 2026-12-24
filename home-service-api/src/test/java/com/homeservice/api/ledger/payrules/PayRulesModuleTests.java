package com.homeservice.api.ledger.payrules;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;
import org.springframework.modulith.core.NamedInterface;

import com.homeservice.api.HomeServiceApiApplication;

/**
 * The pay book is published by the ledger module as its {@code payrules} named interface, while
 * the config type and the evaluation internals stay inside it, so other modules use pay books only
 * through {@link PayRuleService}.
 */
class PayRulesModuleTests {

	static final ApplicationModule LEDGER = ApplicationModules.of(HomeServiceApiApplication.class)
		.getModuleByName("ledger")
		.orElseThrow();

	@Test
	void thePayRulesAreANamedInterfaceOfTheLedger() {
		assertThat(LEDGER.getNamedInterfaces().stream().map(NamedInterface::getName)).contains("payrules");
		assertThat(LEDGER.isExposed(PayRuleService.class)).isTrue();
		assertThat(LEDGER.isExposed(PayFacts.class)).isTrue();
		assertThat(LEDGER.isExposed(PayResult.class)).isTrue();
	}

	@Test
	void theConfigTypeAndTheEvaluationAreNotPublic() {
		assertThat(LEDGER.contains(PayBookConfig.class)).isTrue();
		assertThat(java.lang.reflect.Modifier.isPublic(PayBookConfig.class.getModifiers())).isFalse();
		assertThat(java.lang.reflect.Modifier.isPublic(PayCalculator.class.getModifiers())).isFalse();
		assertThat(java.lang.reflect.Modifier.isPublic(PayBookContent.class.getModifiers())).isFalse();
		assertThat(java.lang.reflect.Modifier.isPublic(PayBook.class.getModifiers())).isFalse();
	}

}
