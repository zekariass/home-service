package com.homeservice.api.scheduling.agreement;

import static java.time.DayOfWeek.MONDAY;
import static java.time.DayOfWeek.THURSDAY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.Money;

class ScheduleRuleTests {

	static final LocalTime NINE = LocalTime.of(9, 0);

	@Test
	void aWeeklyRuleOccursOnItsWeekdaysBetweenItsDatesInItsWeeks() {
		ScheduleRule.Weekly rule = new ScheduleRule.Weekly(LocalDate.of(2028, 9, 7), LocalDate.of(2028, 9, 25),
				EnumSet.of(MONDAY, THURSDAY), NINE, Duration.ofHours(2), 2);

		assertThat(rule.occursOn(LocalDate.of(2028, 9, 4))).as("Monday before the start").isFalse();
		assertThat(rule.occursOn(LocalDate.of(2028, 9, 7))).as("the first Thursday").isTrue();
		assertThat(rule.occursOn(LocalDate.of(2028, 9, 11))).as("Monday of the off week").isFalse();
		assertThat(rule.occursOn(LocalDate.of(2028, 9, 18))).as("Monday two weeks on").isTrue();
		assertThat(rule.occursOn(LocalDate.of(2028, 9, 19))).as("a Tuesday").isFalse();
		assertThat(rule.occursOn(LocalDate.of(2028, 10, 2))).as("after the end").isFalse();
	}

	@Test
	void theModelRefusesShapesItCannotHold() {
		LocalDate day = LocalDate.of(2028, 9, 4);
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ScheduleRule.Weekly(day, null, Set.of(), NINE, Duration.ofHours(1), 1));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ScheduleRule.Weekly(day, day.minusDays(1), Set.of(MONDAY), NINE, Duration.ofHours(1), 1));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ScheduleRule.Weekly(day, null, Set.of(MONDAY), NINE, Duration.ofHours(1), 0));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new ScheduleRule.OneTime(day, LocalTime.of(9, 0, 30), Duration.ofHours(1)));
		assertThatIllegalArgumentException().isThrownBy(() -> new ScheduleRule.OneTime(day, NINE, Duration.ZERO));
		assertThatIllegalArgumentException().isThrownBy(() -> new ScheduleRule.OneTime(day, NINE, Duration.ofSeconds(90)));
		assertThatIllegalArgumentException().isThrownBy(() -> new ScheduleRule.OneTime(day, NINE, Duration.ofHours(25)));
		assertThat(new ScheduleRule.OneTime(day, NINE, Duration.ofHours(24)).duration()).isEqualTo(Duration.ofHours(24));
	}

	@Test
	void aOneTimeOrderHasAOneTimeScheduleAndOtherAgreementsAWeeklyOne() {
		ScheduleRule.OneTime once = new ScheduleRule.OneTime(LocalDate.of(2028, 9, 4), NINE, Duration.ofHours(4));
		ScheduleRule.Weekly weekly = new ScheduleRule.Weekly(LocalDate.of(2028, 9, 4), null, Set.of(MONDAY), NINE,
				Duration.ofHours(4), 1);

		assertThatIllegalArgumentException().isThrownBy(() -> agreement(AgreementKind.ONE_TIME_ORDER, weekly));
		assertThatIllegalArgumentException().isThrownBy(() -> agreement(AgreementKind.RECURRING_PLAN, once));
		assertThatIllegalArgumentException().isThrownBy(() -> agreement(AgreementKind.PLACEMENT, once));
		assertThat(agreement(AgreementKind.ONE_TIME_ORDER, once).schedule()).isEqualTo(once);
	}

	private static NewAgreement agreement(AgreementKind kind, ScheduleRule rule) {
		return new NewAgreement(UuidV7.next(), 1, kind, UuidV7.next(), UuidV7.next(), null, "cleaning.deep",
				SchedulingFixtures.ADDIS_ABABA, rule, Money.of("100.00", "ETB"), null);
	}

}
