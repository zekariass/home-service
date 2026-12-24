package com.homeservice.api.shared.calendar;

import static java.time.temporal.ChronoField.DAY_OF_MONTH;
import static java.time.temporal.ChronoField.MONTH_OF_YEAR;
import static java.time.temporal.ChronoField.YEAR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.threeten.extra.chrono.EthiopicDate;
import tools.jackson.databind.JsonNode;

/**
 * Runs the shared vectors in {@code contracts/test-vectors/ethiopian-calendar.json}. The
 * TypeScript implementation runs the same file.
 */
class EthiopianCalendarVectorsTests {

	static Stream<Arguments> dateConversions() {
		return EthiopianCalendarVectors.named("dateConversions");
	}

	static Stream<Arguments> localTimes() {
		return EthiopianCalendarVectors.named("localTimes");
	}

	static Stream<JsonNode> invalidEthiopianDates() {
		return EthiopianCalendarVectors.section("invalidEthiopianDates");
	}

	static Stream<JsonNode> invalidLocalTimes() {
		return EthiopianCalendarVectors.section("invalidLocalTimes");
	}

	static Stream<String> outOfRangeGregorianDates() {
		return EthiopianCalendarVectors.section("outOfRangeGregorianDates").map(JsonNode::asString);
	}

	@ParameterizedTest
	@MethodSource("dateConversions")
	void gregorianConvertsToTheVectorsEthiopianDate(JsonNode vector) {
		EthiopianDate expected = EthiopianCalendarVectors.ethiopian(vector.path("ethiopian"));

		EthiopianDate actual = EthiopianDate.fromGregorian(EthiopianCalendarVectors.gregorian(vector));

		assertThat(actual).isEqualTo(expected);
		assertThat(actual.isLeapYear()).isEqualTo(vector.path("ethiopianLeapYear").asBoolean());
		assertThat(actual.dayOfWeek()).isEqualTo(DayOfWeek.valueOf(vector.path("dayOfWeek").asString()));
	}

	@ParameterizedTest
	@MethodSource("dateConversions")
	void ethiopianConvertsToTheVectorsGregorianDate(JsonNode vector) {
		EthiopianDate ethiopian = EthiopianCalendarVectors.ethiopian(vector.path("ethiopian"));

		assertThat(ethiopian.toGregorian()).isEqualTo(EthiopianCalendarVectors.gregorian(vector));
	}

	@ParameterizedTest
	@MethodSource("dateConversions")
	void vectorAgreesWithTheThreeTenExtraOracle(JsonNode vector) {
		EthiopicDate oracle = EthiopicDate.from(EthiopianCalendarVectors.gregorian(vector));
		JsonNode ethiopian = vector.path("ethiopian");

		assertThat(oracle.get(YEAR)).isEqualTo(ethiopian.path("year").asInt());
		assertThat(oracle.get(MONTH_OF_YEAR)).isEqualTo(ethiopian.path("month").asInt());
		assertThat(oracle.get(DAY_OF_MONTH)).isEqualTo(ethiopian.path("day").asInt());
		assertThat(oracle.isLeapYear()).isEqualTo(vector.path("ethiopianLeapYear").asBoolean());
	}

	@ParameterizedTest
	@MethodSource("invalidEthiopianDates")
	void invalidEthiopianDateIsRejected(JsonNode vector) {
		assertThatExceptionOfType(DateTimeException.class)
			.as(vector.path("reason").asString())
			.isThrownBy(() -> EthiopianCalendarVectors.ethiopian(vector));
	}

	@ParameterizedTest
	@MethodSource("outOfRangeGregorianDates")
	void gregorianDateOutsideTheSupportedRangeIsRejected(String date) {
		assertThatExceptionOfType(DateTimeException.class)
			.isThrownBy(() -> EthiopianDate.fromGregorian(LocalDate.parse(date)));
	}

	@Test
	void supportedRangeMatchesTheVectors() {
		JsonNode range = EthiopianCalendarVectors.ROOT.path("supportedRange");

		assertThat(EthiopianDate.MIN_GREGORIAN).isEqualTo(LocalDate.parse(range.path("gregorianFrom").asString()));
		assertThat(EthiopianDate.MAX_GREGORIAN).isEqualTo(LocalDate.parse(range.path("gregorianTo").asString()));
	}

	@ParameterizedTest
	@MethodSource("localTimes")
	void wallClockTimeConvertsToTheVectorsLocalTime(JsonNode vector) {
		LocalTime wallClock = LocalTime.parse(vector.path("wallClock").asString());
		JsonNode local = vector.path("local");

		EthiopianLocalTime actual = EthiopianLocalTime.from(wallClock);

		assertThat(actual).isEqualTo(new EthiopianLocalTime(local.path("hour").asInt(), local.path("minute").asInt(),
				EthiopianDayPeriod.valueOf(vector.path("dayPeriod").asString())));
	}

	@ParameterizedTest
	@MethodSource("localTimes")
	void wallClockTimeFormatsAsTheVectorsEnglishText(JsonNode vector) {
		LocalTime wallClock = LocalTime.parse(vector.path("wallClock").asString());

		assertThat(EthiopianTimeFormatter.formatEnglish(wallClock)).isEqualTo(vector.path("english").asString());
	}

	@ParameterizedTest
	@MethodSource("invalidLocalTimes")
	void invalidLocalTimeIsRejected(JsonNode vector) {
		EthiopianDayPeriod dayPeriod = EthiopianDayPeriod.valueOf(vector.path("dayPeriod").asString());

		assertThatExceptionOfType(DateTimeException.class).as(vector.path("reason").asString())
			.isThrownBy(() -> new EthiopianLocalTime(vector.path("hour").asInt(), vector.path("minute").asInt(), dayPeriod));
	}

	@Test
	void monthNamesMatchTheVectors() {
		Set<String> fromVectors = EthiopianCalendarVectors.section("monthNames")
			.map(month -> month.path("month").asInt() + "|" + month.path("english").asString() + "|"
					+ month.path("amharic").asString())
			.collect(Collectors.toSet());
		Set<String> fromCode = Arrays.stream(EthiopianMonth.values())
			.map(month -> month.number() + "|" + month.englishName() + "|" + month.amharicName())
			.collect(Collectors.toSet());

		assertThat(fromCode).isEqualTo(fromVectors).hasSize(13);
	}

	@Test
	void dayPeriodsMatchTheVectors() {
		Set<String> fromVectors = EthiopianCalendarVectors.section("dayPeriods").map(period -> {
			EthiopianDayPeriod dayPeriod = EthiopianDayPeriod.valueOf(period.path("id").asString());
			LocalTime from = LocalTime.parse(period.path("from").asString());
			String before = period.path("before").asString();
			LocalTime last = ("24:00".equals(before) ? LocalTime.MIDNIGHT : LocalTime.parse(before)).minusMinutes(1);
			assertThat(EthiopianDayPeriod.of(from)).as("from %s", from).isEqualTo(dayPeriod);
			assertThat(EthiopianDayPeriod.of(last)).as("last minute %s", last).isEqualTo(dayPeriod);
			return dayPeriod + "|" + period.path("english").asString() + "|" + period.path("amharic").asString();
		}).collect(Collectors.toSet());
		Set<String> fromCode = Arrays.stream(EthiopianDayPeriod.values())
			.map(period -> period + "|" + period.englishName() + "|" + period.amharicName())
			.collect(Collectors.toSet());

		assertThat(fromCode).isEqualTo(fromVectors).hasSize(4);
	}

	@Test
	void everyCitedSourceIsDeclared() {
		Set<String> declared = EthiopianCalendarVectors.section("sources")
			.map(source -> source.path("id").asString())
			.collect(Collectors.toSet());

		Stream.of("dateConversions", "localTimes", "monthNames", "dayPeriods")
			.flatMap(EthiopianCalendarVectors::section)
			.forEach(vector -> {
				assertThat(vector.path("sources").isArray() && !vector.path("sources").isEmpty())
					.as("%s cites a source", vector)
					.isTrue();
				vector.path("sources").values().forEach(id -> assertThat(declared).contains(id.asString()));
			});
	}

}
