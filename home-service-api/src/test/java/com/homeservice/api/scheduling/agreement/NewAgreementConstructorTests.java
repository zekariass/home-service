package com.homeservice.api.scheduling.agreement;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.ZoneId;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.money.Money;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;

/**
 * The 11-argument {@link NewAgreement} constructor makes an agreement without a service-location
 * snapshot. It is test-only (Plan P1.SL): production code, booking above all, must pass a
 * snapshot, or assignment can never search candidates for the agreement's visits.
 */
class NewAgreementConstructorTests {

	static final ArchRule NO_AGREEMENT_WITHOUT_A_LOCATION = noClasses().should()
		.callConstructor(NewAgreement.class, UUID.class, int.class, AgreementKind.class, UUID.class, UUID.class,
				UUID.class, String.class, ZoneId.class, ScheduleRule.class, Money.class, HolidayRule.class)
		.because("production code passes a service-location snapshot (NewServiceLocation, Plan P1.SL)");

	@Test
	void productionCodeNeverMakesAnAgreementWithoutALocation() {
		JavaClasses production = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("com.homeservice.api");

		NO_AGREEMENT_WITHOUT_A_LOCATION.check(production);
	}

	@Test
	void theRuleCatchesACallOfTheLegacyConstructor() {
		JavaClasses offender = new ClassFileImporter().importClasses(SchedulingFixtures.class);

		assertThatThrownBy(() -> NO_AGREEMENT_WITHOUT_A_LOCATION.check(offender)).isInstanceOf(AssertionError.class)
			.hasMessageContaining("NewAgreement.<init>");
	}

}
