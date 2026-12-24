package com.homeservice.api.shared.storage;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;

import com.homeservice.api.shared.storage.offenders.RogueFileAccessPolicies;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;

/**
 * The file access policy decides who receives personal documents, so only identity and access
 * (P0.12) may replace the default in this package. A policy implemented or a policy bean declared
 * anywhere else fails the build, and, for what the build can't see (a lambda, a bean registered
 * programmatically), the application refuses to start.
 */
class FileAccessPolicyBoundaryTests {

	static final String[] ALLOWED_PACKAGES = { "com.homeservice.api.identity..", "com.homeservice.api.shared.storage" };

	static final ArchRule ONLY_IDENTITY_IMPLEMENTS_THE_POLICY = classes().that()
		.implement(FileAccessPolicy.class)
		.should()
		.resideInAnyPackage(ALLOWED_PACKAGES)
		.because("only identity and access decides who may download stored files");

	static final ArchRule ONLY_IDENTITY_DECLARES_THE_POLICY_BEAN = methods().that()
		.areAnnotatedWith(Bean.class)
		.and()
		.haveRawReturnType(assignableTo(FileAccessPolicy.class))
		.should()
		.beDeclaredInClassesThat()
		.resideInAnyPackage(ALLOWED_PACKAGES)
		.allowEmptyShould(true)
		.because("only identity and access decides who may download stored files");

	@Test
	void onlyIdentityAndThisPackageDefineTheFileAccessPolicy() {
		JavaClasses production = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("com.homeservice.api");

		ONLY_IDENTITY_IMPLEMENTS_THE_POLICY.check(production);
		ONLY_IDENTITY_DECLARES_THE_POLICY_BEAN.check(production);
	}

	@Test
	void theRulesCatchAPolicyDefinedElsewhere() {
		JavaClasses offenders = new ClassFileImporter().importClasses(RogueFileAccessPolicies.AllowEverything.class,
				RogueFileAccessPolicies.DeclaresABean.class, FileAccessPolicy.class);

		assertThatThrownBy(() -> ONLY_IDENTITY_IMPLEMENTS_THE_POLICY.check(offenders)).isInstanceOf(AssertionError.class)
			.hasMessageContaining("AllowEverything");
		assertThatThrownBy(() -> ONLY_IDENTITY_DECLARES_THE_POLICY_BEAN.check(offenders))
			.isInstanceOf(AssertionError.class)
			.hasMessageContaining("allowEverything");
	}

	@Test
	void startupRefusesAPolicyFromAnotherPackage() {
		assertThatThrownBy(() -> StorageConfiguration.requireAllowedPolicy(new RogueFileAccessPolicies.AllowEverything()))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("AllowEverything");
		assertThatCode(() -> StorageConfiguration.requireAllowedPolicy(new OwnerOnlyFileAccessPolicy()))
			.doesNotThrowAnyException();
	}

}
