package com.homeservice.api.ledger.payrules;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;

/**
 * The pay book is separate from the price book (Design §10.8): the pay rules may not depend on any
 * module that knows a customer price, discount, promotion, credit or invoice. With
 * {@code PayFactsTests} this proves that changing a customer discount cannot change provider pay:
 * the facts carry no customer amount, and the code cannot fetch one.
 */
class PayRulesDependencyTests {

	static final ArchRule NO_CUSTOMER_PRICING = noDependencyOn("com.homeservice.api.pricing..",
			"com.homeservice.api.promotions..", "com.homeservice.api.billing..", "com.homeservice.api.booking..",
			"com.homeservice.api.customer..");

	/** The rule: no class of the pay rules depends on a class in any of {@code packages}. */
	static ArchRule noDependencyOn(String... packages) {
		return noClasses().that()
			.resideInAPackage("com.homeservice.api.ledger.payrules..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage(packages)
			.because("provider pay must not depend on customer pricing (Design §10.8)");
	}

	@Test
	void thePayRulesDoNotDependOnCustomerPricing() {
		JavaClasses production = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("com.homeservice.api");

		NO_CUSTOMER_PRICING.check(production);
	}

	@Test
	void theRuleCatchesADependency() {
		// The pricing, promotions, billing, booking and customer modules have no classes yet, so
		// the rule is shown to work with a module that has: a pay-rules class using markets.
		JavaClasses leaky = new ClassFileImporter().importClasses(LeakyPayRule.class);

		assertThatThrownBy(() -> noDependencyOn("com.homeservice.api.markets..").check(leaky))
			.isInstanceOf(AssertionError.class)
			.hasMessageContaining("LeakyPayRule");
	}

	/** A pay-rules class that reads another module: what the rule refuses. */
	static final class LeakyPayRule {

		Class<?> markets() {
			return com.homeservice.api.markets.MarketService.class;
		}

	}

}
