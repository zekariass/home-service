package com.homeservice.api.shared.time;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

/**
 * Enforces the time rule (AGENTS.md, Design §15.5): production code reads the current time only
 * from the injected {@link Clock}, so tests can control it. Only {@code ClockConfiguration}, which
 * creates that clock, may touch the system clock.
 */
class ClockUsageTests {

	static final ArchRule NO_DIRECT_SYSTEM_TIME = noClasses().that()
		.doNotHaveFullyQualifiedName("com.homeservice.api.shared.time.ClockConfiguration")
		.should()
		.callMethod(Instant.class, "now")
		.orShould().callMethod(LocalDate.class, "now")
		.orShould().callMethod(LocalDate.class, "now", ZoneId.class)
		.orShould().callMethod(LocalDateTime.class, "now")
		.orShould().callMethod(LocalDateTime.class, "now", ZoneId.class)
		.orShould().callMethod(LocalTime.class, "now")
		.orShould().callMethod(LocalTime.class, "now", ZoneId.class)
		.orShould().callMethod(OffsetDateTime.class, "now")
		.orShould().callMethod(OffsetDateTime.class, "now", ZoneId.class)
		.orShould().callMethod(ZonedDateTime.class, "now")
		.orShould().callMethod(ZonedDateTime.class, "now", ZoneId.class)
		.orShould().callMethod(System.class, "currentTimeMillis")
		.orShould().callMethod(Clock.class, "systemUTC")
		.orShould().callMethod(Clock.class, "systemDefaultZone")
		.orShould().callMethod(Clock.class, "system", ZoneId.class)
		.because("the current time comes from the injected Clock bean (AGENTS.md section 7)");

	@Test
	void productionCodeReadsTimeOnlyFromTheInjectedClock() {
		JavaClasses production = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("com.homeservice.api");

		NO_DIRECT_SYSTEM_TIME.check(production);
	}

	@Test
	void theRuleCatchesADirectCall() {
		JavaClasses offender = new ClassFileImporter().importClasses(ReadsTheSystemClock.class);

		assertThatThrownBy(() -> NO_DIRECT_SYSTEM_TIME.check(offender)).isInstanceOf(AssertionError.class)
			.hasMessageContaining("Instant.now()");
	}

	static class ReadsTheSystemClock {

		Instant now() {
			return Instant.now();
		}

	}

}
