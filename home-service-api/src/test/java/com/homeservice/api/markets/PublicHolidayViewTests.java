package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.homeservice.api.markets.persistence.PublicHolidayEntity;

/**
 * Holiday dates per year. The Ethiopian-calendar rules are checked against the Gregorian dates
 * the holidays are publicly known by (Adwa 2 March, Patriots' Victory 5 May, Derg 28 May, and
 * Enkutatash and Meskel moving by a day before a Gregorian leap year).
 */
class PublicHolidayViewTests {

	@ParameterizedTest(name = "{0}/{1} Ethiopian in {2} is {3}")
	@CsvSource({ "1, 1, 2027, 2027-09-12", "1, 1, 2028, 2028-09-11", "1, 1, 2023, 2023-09-12", "1, 1, 2024, 2024-09-11",
			"1, 17, 2027, 2027-09-28", "1, 17, 2028, 2028-09-27", "6, 23, 2027, 2027-03-02", "6, 23, 2028, 2028-03-02",
			"8, 27, 2027, 2027-05-05", "8, 27, 2028, 2028-05-05", "9, 20, 2027, 2027-05-28", "9, 20, 2028, 2028-05-28" })
	void ethiopianFixedHolidaysFallOnTheirKnownGregorianDates(int month, int day, int year, LocalDate expected) {
		PublicHolidayView holiday = new PublicHolidayView("TEST", HolidayDateRule.ETHIOPIAN_FIXED, month, day, Set.of(),
				List.of());

		assertThat(holiday.datesIn(year)).containsExactly(expected);
	}

	@Test
	void pagumeSixOnlyOccursInEthiopianLeapYears() {
		PublicHolidayView holiday = new PublicHolidayView("TEST", HolidayDateRule.ETHIOPIAN_FIXED, 13, 6, Set.of(), List.of());

		// Ethiopian 2019 is a leap year: Pagume 6, 2019 is 11 September 2027.
		assertThat(holiday.datesIn(2027)).containsExactly(LocalDate.of(2027, 9, 11));
		assertThat(holiday.datesIn(2028)).isEmpty();
	}

	@Test
	void gregorianFixedHolidaysRepeatOnTheSameDay() {
		PublicHolidayView labourDay = new PublicHolidayView("LABOUR_DAY", HolidayDateRule.GREGORIAN_FIXED, 5, 1, Set.of(),
				List.of());
		PublicHolidayView leapDay = new PublicHolidayView("TEST", HolidayDateRule.GREGORIAN_FIXED, 2, 29, Set.of(), List.of());

		assertThat(labourDay.datesIn(2027)).containsExactly(LocalDate.of(2027, 5, 1));
		assertThat(leapDay.datesIn(2028)).containsExactly(LocalDate.of(2028, 2, 29));
		assertThat(leapDay.datesIn(2027)).isEmpty();
	}

	@Test
	void announcedHolidaysHaveOnlyTheirAnnouncedDates() {
		PublicHolidayView eid = new PublicHolidayView("EID_AL_FITR", HolidayDateRule.ANNOUNCED, null, null,
				Set.of(LocalDate.of(2027, 3, 10), LocalDate.of(2028, 2, 27)), List.of());
		PublicHolidayView notYetAnnounced = new PublicHolidayView("FASIKA", HolidayDateRule.ANNOUNCED, null, null, Set.of(),
				List.of());

		assertThat(eid.datesIn(2027)).containsExactly(LocalDate.of(2027, 3, 10));
		assertThat(eid.datesIn(2029)).isEmpty();
		assertThat(notYetAnnounced.datesIn(2027)).isEmpty();
	}

	@Test
	void aRuleMustMatchItsKind() {
		assertThatThrownBy(() -> new PublicHolidayView("X", HolidayDateRule.ANNOUNCED, 1, 1, Set.of(), List.of()))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new PublicHolidayView("X", HolidayDateRule.GREGORIAN_FIXED, null, null, Set.of(), List.of()))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new PublicHolidayView("X", HolidayDateRule.ETHIOPIAN_FIXED, 1, null, Set.of(), List.of()))
			.isInstanceOf(IllegalArgumentException.class);
	}

	/** A mistyped rule would otherwise never occur, silently: it is rejected instead. */
	@ParameterizedTest(name = "{0} month {1} day {2}")
	@CsvSource({ "GREGORIAN_FIXED, 4, 31", "GREGORIAN_FIXED, 2, 30", "GREGORIAN_FIXED, 13, 1", "GREGORIAN_FIXED, 1, 0",
			"GREGORIAN_FIXED, 0, 1", "ETHIOPIAN_FIXED, 1, 31", "ETHIOPIAN_FIXED, 13, 7", "ETHIOPIAN_FIXED, 14, 1",
			"ETHIOPIAN_FIXED, 1, 0" })
	void aRuleForADayThatNeverExistsIsRejected(HolidayDateRule rule, int month, int day) {
		assertThatThrownBy(() -> new PublicHolidayView("TYPO", rule, month, day, Set.of(), List.of()))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("never exists");
		assertThatThrownBy(() -> PublicHolidayEntity.fixed("TYPO", rule, month, day))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@ParameterizedTest(name = "{0} month {1} day {2}")
	@CsvSource({ "GREGORIAN_FIXED, 2, 29", "GREGORIAN_FIXED, 12, 31", "ETHIOPIAN_FIXED, 13, 6", "ETHIOPIAN_FIXED, 12, 30" })
	void rulesForDaysThatExistInSomeYearAreAccepted(HolidayDateRule rule, int month, int day) {
		assertThat(new PublicHolidayView("OK", rule, month, day, Set.of(), List.of()).ruleDay()).isEqualTo(day);
		assertThat(PublicHolidayEntity.fixed("OK", rule, month, day).getRuleDay()).isEqualTo(day);
	}

	@Test
	void holidayDatesAnswerForAnyYear() {
		HolidayDates dates = new HolidayDates(List.of(
				new PublicHolidayView("MESKEL", HolidayDateRule.ETHIOPIAN_FIXED, 1, 17, Set.of(), List.of()),
				new PublicHolidayView("LABOUR_DAY", HolidayDateRule.GREGORIAN_FIXED, 5, 1, Set.of(), List.of())));

		assertThat(dates.test(LocalDate.of(2027, 9, 28))).isTrue();
		assertThat(dates.test(LocalDate.of(2027, 9, 27))).isFalse();
		assertThat(dates.test(LocalDate.of(2031, 5, 1))).isTrue();
		assertThat(dates.test(LocalDate.of(2031, 5, 2))).isFalse();
	}

}
