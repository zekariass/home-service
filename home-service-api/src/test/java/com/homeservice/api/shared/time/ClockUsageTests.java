package com.homeservice.api.shared.time;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMembers;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.MonthDay;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.CurrentTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
		.orShould().callMethod(OffsetTime.class, "now")
		.orShould().callMethod(OffsetTime.class, "now", ZoneId.class)
		.orShould().callMethod(Year.class, "now")
		.orShould().callMethod(Year.class, "now", ZoneId.class)
		.orShould().callMethod(YearMonth.class, "now")
		.orShould().callMethod(YearMonth.class, "now", ZoneId.class)
		.orShould().callMethod(MonthDay.class, "now")
		.orShould().callMethod(MonthDay.class, "now", ZoneId.class)
		.orShould().callConstructor(Date.class)
		.orShould().callMethod(Calendar.class, "getInstance")
		.orShould().callMethod(Calendar.class, "getInstance", TimeZone.class)
		.orShould().callMethod(Calendar.class, "getInstance", Locale.class)
		.orShould().callMethod(Calendar.class, "getInstance", TimeZone.class, Locale.class)
		.because("the current time comes from the injected Clock bean (AGENTS.md section 7)");

	/** Hibernate's generated timestamps read the database or JVM time, not the application Clock. */
	static final ArchRule NO_HIBERNATE_GENERATED_TIMESTAMPS = noMembers()
		.should().beAnnotatedWith(CreationTimestamp.class)
		.orShould().beAnnotatedWith(UpdateTimestamp.class)
		.orShould().beAnnotatedWith(CurrentTimestamp.class)
		.because("entity timestamps come from BaseEntity's auditing, which uses the Clock bean");

	@Test
	void productionCodeReadsTimeOnlyFromTheInjectedClock() {
		JavaClasses production = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
			.importPackages("com.homeservice.api");

		NO_DIRECT_SYSTEM_TIME.check(production);
		NO_HIBERNATE_GENERATED_TIMESTAMPS.check(production);
	}

	@Test
	void theRuleCatchesADirectCall() {
		JavaClasses offender = new ClassFileImporter().importClasses(ReadsTheSystemClock.class);

		assertThatThrownBy(() -> NO_DIRECT_SYSTEM_TIME.check(offender)).isInstanceOf(AssertionError.class)
			.hasMessageContaining("Instant.now()");
	}

	@ParameterizedTest
	@ValueSource(classes = { UsesDate.class, UsesCalendar.class, UsesYearMonth.class, UsesOffsetTime.class })
	void theRuleCatchesLegacyAndLessCommonSystemTimeCalls(Class<?> offender) {
		assertThatThrownBy(() -> NO_DIRECT_SYSTEM_TIME.check(new ClassFileImporter().importClasses(offender)))
			.isInstanceOf(AssertionError.class);
	}

	@Test
	void theRuleCatchesHibernateGeneratedTimestamps() {
		assertThatThrownBy(() -> NO_HIBERNATE_GENERATED_TIMESTAMPS
			.check(new ClassFileImporter().importClasses(UsesCreationTimestamp.class)))
			.isInstanceOf(AssertionError.class)
			.hasMessageContaining("CreationTimestamp");
	}

	static class ReadsTheSystemClock {

		Instant now() {
			return Instant.now();
		}

	}

	static class UsesDate {

		Date now() {
			return new Date();
		}

	}

	static class UsesCalendar {

		Calendar now() {
			return Calendar.getInstance();
		}

	}

	static class UsesYearMonth {

		YearMonth now() {
			return YearMonth.now();
		}

	}

	static class UsesOffsetTime {

		OffsetTime now() {
			return OffsetTime.now(ZoneId.of("UTC"));
		}

	}

	static class UsesCreationTimestamp {

		@CreationTimestamp
		Instant createdAt;

	}

}
