package com.homeservice.api.communications.template;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import com.ibm.icu.util.ULocale;

import com.homeservice.api.communications.TemplateArgument;

/**
 * Rendering: ICU MessageFormat with named arguments and plural rules per language, and dates and
 * times through {@code shared.calendar} in Ethiopia (Design §13.2).
 */
class TemplateRendererTests {

	private static final LocalDate CHRISTMAS_EVE = LocalDate.of(2026, 12, 24);

	@Test
	void namedArgumentsAreFilledIn() {
		String text = TemplateRenderer.render("Hello {name}, your code is {code}.", "en",
				Map.of("name", TemplateArgument.text("Test Customer"), "code", TemplateArgument.text("AB12")),
				CalendarDisplay.INTERNATIONAL);

		assertThat(text).isEqualTo("Hello Test Customer, your code is AB12.");
	}

	@ParameterizedTest(name = "{0} visits in {1}")
	@CsvSource({ "1, en, You have 1 visit.", "3, en, You have 3 visits.", "0, en, You have 0 visits." })
	void pluralsFollowTheLanguagesRules(long count, String language, String expected) {
		String text = TemplateRenderer.render("You have {count, plural, one {# visit} other {# visits}}.", language,
				Map.of("count", TemplateArgument.number(count)), CalendarDisplay.INTERNATIONAL);

		assertThat(text).isEqualTo(expected);
	}

	@Test
	void amharicPluralRulesTreatZeroAndOneAsOne() {
		// CLDR: Amharic "one" is i = 0 or n = 1, unlike English.
		String pattern = "{count, plural, one {ONE} other {OTHER}}";

		assertThat(TemplateRenderer.render(pattern, "am", Map.of("count", TemplateArgument.number(0)),
				CalendarDisplay.INTERNATIONAL)).isEqualTo("ONE");
		assertThat(TemplateRenderer.render(pattern, "en", Map.of("count", TemplateArgument.number(0)),
				CalendarDisplay.INTERNATIONAL)).isEqualTo("OTHER");
	}

	@Test
	void aMissingArgumentIsRefusedInsteadOfSendingARawPlaceholder() {
		assertThatExceptionOfType(TemplateRenderer.MissingArgumentsException.class)
			.isThrownBy(() -> TemplateRenderer.render("On {visitDate} at {visitTime}", "en",
					Map.of("visitDate", TemplateArgument.date(CHRISTMAS_EVE)), CalendarDisplay.INTERNATIONAL))
			.satisfies(missing -> assertThat(missing.missing()).containsExactly("visitTime"));
	}

	@Test
	void anArgumentUsedOnlyInsideAPluralBranchIsMissingToo() {
		String pattern = "{count, plural, one {One visit with {providerName}} other {# visits}}";

		assertThatExceptionOfType(TemplateRenderer.MissingArgumentsException.class)
			.isThrownBy(() -> TemplateRenderer.render(pattern, "en", Map.of("count", TemplateArgument.number(1)),
					CalendarDisplay.INTERNATIONAL))
			.satisfies(missing -> assertThat(missing.missing()).containsExactly("providerName"));
		assertThat(TemplateRenderer.argumentNames(pattern)).containsExactly("count", "providerName");
	}

	@Test
	void argumentsInsideSelectBranchesAreFound() {
		assertThat(TemplateRenderer.argumentNames("{kind, select, visit {On {visitDate}} other {Soon}}"))
			.containsExactly("kind", "visitDate");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "On {day, date, long}", "At {at, time, short}", "{count, choice, 0#none|1#one}",
			"On {d, Date, long}", "At {t, TIME}", "{count, Choice, 0#none|1#one}", "Hello {0}" })
	void typedDatesTimesChoicesAndNumberedArgumentsAreRejected(String pattern) {
		assertThatIllegalArgumentException().isThrownBy(() -> TemplateRenderer.argumentNames(pattern));
	}

	@Test
	void numberArgumentsAreAllowed() {
		assertThat(TemplateRenderer.argumentNames("{amount, number, integer} left")).containsExactly("amount");
	}

	@Test
	void anInvalidPatternIsRejected() {
		assertThatIllegalArgumentException().isThrownBy(() -> TemplateRenderer.argumentNames("Hello {name"));
		assertThat(TemplateRenderer.argumentNames("{b} and {a, plural, other {#}}")).containsExactly("a", "b");
	}

	@Test
	void apostrophesNeedNoEscaping() {
		assertThat(TemplateRenderer.render("It's {name}'s visit", "en", Map.of("name", TemplateArgument.text("Test Customer One")),
				CalendarDisplay.INTERNATIONAL)).isEqualTo("It's Test Customer One's visit");
	}

	@Test
	void inEthiopiaADateIsTheEthiopianDateWithTheGregorianDateAlongside() {
		assertThat(TemplateValueFormatter.formatDate(CHRISTMAS_EVE, ULocale.ENGLISH,
				CalendarDisplay.ETHIOPIAN_WITH_INTERNATIONAL))
			.isEqualTo("Tahsas 15, 2019 (December 24, 2026)");
		assertThat(TemplateValueFormatter.formatDate(CHRISTMAS_EVE, ULocale.forLanguageTag("am"),
				CalendarDisplay.ETHIOPIAN_WITH_INTERNATIONAL))
			.startsWith("ታኅሣሥ 15, 2019 (")
			.contains("2026");
	}

	@Test
	void elsewhereADateIsTheGregorianDateOnly() {
		assertThat(TemplateValueFormatter.formatDate(CHRISTMAS_EVE, ULocale.ENGLISH,
				CalendarDisplay.INTERNATIONAL))
			.isEqualTo("December 24, 2026");
	}

	@Test
	void inEthiopiaATimeShowsBothConventions() {
		LocalTime eightAm = LocalTime.of(8, 0);

		assertThat(TemplateValueFormatter.formatTime(eightAm, ULocale.ENGLISH,
				CalendarDisplay.ETHIOPIAN_WITH_INTERNATIONAL))
			.isEqualTo("8:00 AM (2:00 local time)");
		assertThat(TemplateValueFormatter.formatTime(eightAm, ULocale.forLanguageTag("am"),
				CalendarDisplay.ETHIOPIAN_WITH_INTERNATIONAL))
			.isEqualTo("2:00 ጥዋት (08:00)");
		assertThat(TemplateValueFormatter.formatTime(LocalTime.of(19, 30), ULocale.forLanguageTag("am"),
				CalendarDisplay.ETHIOPIAN_WITH_INTERNATIONAL))
			.isEqualTo("1:30 በምሽት (19:30)");
	}

	@Test
	void theSampleTemplateRendersInBothLanguages() {
		Map<String, TemplateArgument> arguments = Map.of("visitDate", TemplateArgument.date(CHRISTMAS_EVE), "visitTime",
				TemplateArgument.time(LocalTime.of(14, 0)));

		assertThat(TemplateRenderer.render("Illustrative sample: your visit is on {visitDate} at {visitTime}.", "en",
				arguments, CalendarDisplay.ETHIOPIAN_WITH_INTERNATIONAL))
			.isEqualTo("Illustrative sample: your visit is on Tahsas 15, 2019 (December 24, 2026) at 2:00 PM"
					+ " (8:00 local time).");
		assertThat(TemplateRenderer.render("የናሙና መልዕክት፦ ጉብኝትዎ {visitDate} {visitTime} ላይ ነው።", "am", arguments,
				CalendarDisplay.ETHIOPIAN_WITH_INTERNATIONAL))
			.startsWith("የናሙና መልዕክት፦ ጉብኝትዎ ታኅሣሥ 15, 2019 (")
			.endsWith(" 8:00 ከሰዓት (14:00) ላይ ነው።");
	}

}
