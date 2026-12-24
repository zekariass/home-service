package com.homeservice.api.ledger.payrules;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

	/**
	 * The real rule refuses a dependency on each forbidden module. Those modules have no classes
	 * yet, so a pay-rules class that uses one cannot be compiled: the test generates its bytecode
	 * instead, a class with a field of a type in the forbidden package.
	 */
	@ParameterizedTest
	@ValueSource(strings = { "pricing", "pricing.persistence", "promotions", "billing", "booking", "customer.web" })
	void theRuleCatchesADependencyOnEachForbiddenModule(String forbidden, @TempDir Path classes) throws IOException {
		String leakyName = "com.homeservice.api.ledger.payrules.GeneratedLeakyPayRule";
		byte[] leaky = ClassFile.of()
			.build(ClassDesc.of(leakyName),
					leakyClass -> leakyClass.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL)
						.withSuperclass(ConstantDescs.CD_Object)
						.withField("leak", ClassDesc.of("com.homeservice.api." + forbidden + ".Leak"),
								ClassFile.ACC_PRIVATE));
		Path file = classes.resolve(leakyName.replace('.', '/') + ".class");
		Files.createDirectories(file.getParent());
		Files.write(file, leaky);
		JavaClasses imported = new ClassFileImporter().importPath(classes);

		assertThatThrownBy(() -> NO_CUSTOMER_PRICING.check(imported)).isInstanceOf(AssertionError.class)
			.hasMessageContaining("GeneratedLeakyPayRule")
			.hasMessageContaining("com.homeservice.api." + forbidden + ".Leak");
	}

	@Test
	void theRuleAllowsTheModulesThePayRulesMayUse(@TempDir Path classes) throws IOException {
		String name = "com.homeservice.api.ledger.payrules.GeneratedPayRule";
		byte[] allowed = ClassFile.of()
			.build(ClassDesc.of(name),
					payRule -> payRule.withFlags(ClassFile.ACC_PUBLIC | ClassFile.ACC_FINAL)
						.withSuperclass(ConstantDescs.CD_Object)
						.withField("calendar", ClassDesc.of("com.homeservice.api.markets.BusinessCalendarService"),
								ClassFile.ACC_PRIVATE));
		Path file = classes.resolve(name.replace('.', '/') + ".class");
		Files.createDirectories(file.getParent());
		Files.write(file, allowed);

		NO_CUSTOMER_PRICING.check(new ClassFileImporter().importPath(classes));
	}

}
