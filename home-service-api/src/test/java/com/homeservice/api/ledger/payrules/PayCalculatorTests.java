package com.homeservice.api.ledger.payrules;

import static com.homeservice.api.ledger.payrules.IllustrativePayBooks.ETB_COMMISSION;
import static com.homeservice.api.ledger.payrules.IllustrativePayBooks.ETB_HOURLY;
import static com.homeservice.api.ledger.payrules.IllustrativePayBooks.ETB_MIXED;
import static com.homeservice.api.ledger.payrules.IllustrativePayBooks.UGX_HOURLY;
import static com.homeservice.api.ledger.payrules.IllustrativePayBooks.evaluate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import com.homeservice.api.ledger.payrules.PayBook.PaidTime;
import com.homeservice.api.shared.money.CurrencyMismatchException;
import com.homeservice.api.shared.money.Money;

/**
 * The pay evaluation as a pure function, rule type by rule type and in the documented order. All
 * values are illustrative ({@link IllustrativePayBooks}).
 */
class PayCalculatorTests {

	static final ZoneId ADDIS_ABABA = ZoneId.of("Africa/Addis_Ababa");

	static final ZoneId KAMPALA = ZoneId.of("Africa/Kampala");

	static final UUID ASSIGNMENT = UUID.fromString("01a2a257-0000-7000-8000-000000000001");

	static final UUID OCCURRENCE = UUID.fromString("01a2a257-0000-7000-8000-0000000000c1");

	/** 09:00 in Addis Ababa. */
	static final Instant NINE = Instant.parse("2031-03-04T06:00:00Z");

	// --- Base pay ---

	@Test
	void hourlyPayIsTheRateTimesThePaidTimeRoundedToItsStep() {
		PayResult pay = evaluate(ETB_HOURLY, completed("cleaning.standard", null, minutes(127)), false);

		assertThat(pay.lines()).extracting(PayLine::ruleId).containsExactly("standard-hourly", "transport");
		PayLine base = pay.lines().getFirst();
		assertThat(base.paidTime()).isEqualTo(Duration.ofMinutes(135));
		assertThat(base.rate()).isEqualTo(etb("60.00"));
		assertThat(base.amount()).isEqualTo(etb("135.00"));
		assertThat(pay.total()).isEqualTo(etb("175.00"));
		assertThat(pay.total().amount().scale()).isEqualTo(2);
	}

	@Test
	void theFirstMatchingBaseRuleApplies() {
		PayResult senior = evaluate(ETB_HOURLY, completed("cleaning.standard", "level-2", minutes(120)), false);
		PayResult otherLevel = evaluate(ETB_HOURLY, completed("cleaning.standard", "level-1", minutes(120)), false);

		assertThat(senior.lines().getFirst().ruleId()).isEqualTo("senior-hourly");
		assertThat(senior.lines().getFirst().amount()).isEqualTo(etb("160.00"));
		assertThat(otherLevel.lines().getFirst().ruleId()).isEqualTo("standard-hourly");
		assertThat(otherLevel.lines().getFirst().amount()).isEqualTo(etb("120.00"));
	}

	@Test
	void aShiftRateAndAPerJobRatePayTheirAmountWhateverTheLength() {
		PayResult shift = evaluate(ETB_MIXED, completed("placement.live-out", null, minutes(9 * 60)), false);
		PayResult longShift = evaluate(ETB_MIXED, completed("placement.live-out", null, minutes(11 * 60)), false);
		PayResult job = evaluate(ETB_MIXED, completed("handyman.tv-mount", null, minutes(50)), false);

		assertThat(shift.lines()).singleElement().satisfies(line -> {
			assertThat(line.type()).isEqualTo(PayRuleType.SHIFT_RATE);
			assertThat(line.amount()).isEqualTo(etb("450.00"));
			assertThat(line.paidTime()).isNull();
		});
		assertThat(longShift.total()).isEqualTo(shift.total());
		assertThat(job.lines()).singleElement().satisfies(line -> {
			assertThat(line.type()).isEqualTo(PayRuleType.PER_JOB);
			assertThat(line.amount()).isEqualTo(etb("300.00"));
		});
	}

	@Test
	void aCommissionPaysTheProviderTheRestOfTheCommissionableAmount() {
		PayResult pay = evaluate(ETB_COMMISSION,
				completed("cleaning.standard", null, minutes(120)).withCommissionableAmount(etb("999.99")), false);

		PayLine base = pay.lines().getFirst();
		assertThat(base.type()).isEqualTo(PayRuleType.COMMISSION_PERCENTAGE);
		assertThat(base.basis()).isEqualTo(etb("999.99"));
		assertThat(base.factor()).isEqualByComparingTo("20");
		// 999.99 x 80 / 100 = 799.992, rounded once, half up, to 0.01.
		assertThat(base.amount()).isEqualTo(etb("799.99"));
		assertThat(pay.total()).isEqualTo(etb("839.99"));
	}

	@Test
	void aCommissionWithoutACommissionableAmountIsRefused() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> evaluate(ETB_COMMISSION, completed("cleaning.standard", null, minutes(120)), false))
			.withMessageContaining("commissionable amount");
	}

	@Test
	void aCommissionableAmountInAnotherCurrencyIsRefused() {
		PayFacts facts = completed("cleaning.standard", null, minutes(120))
			.withCommissionableAmount(Money.of("1000", "UGX"));

		assertThatExceptionOfType(CurrencyMismatchException.class)
			.isThrownBy(() -> evaluate(ETB_COMMISSION, facts, false));
	}

	@Test
	void aCommissionableAmountIsIgnoredWhenNoCommissionApplies() {
		PayFacts facts = completed("cleaning.standard", null, minutes(120))
			.withCommissionableAmount(Money.of("1000", "UGX"));

		assertThat(evaluate(ETB_HOURLY, facts, false).total()).isEqualTo(etb("160.00"));
	}

	@Test
	void withoutAMatchingBaseRuleNothingIsAssumed() {
		String placementsOnly = ETB_MIXED.replace(
				"{\"id\": \"standard-hourly\", \"type\": \"HOURLY_RATE\", \"rate\": \"60.00\"},", "")
			.replace("\"paidTime\": {\"step\": \"PT1M\", \"mode\": \"DOWN\"},", "");

		assertThatExceptionOfType(NoApplicablePayRuleException.class)
			.isThrownBy(() -> evaluate(placementsOnly, completed("cleaning.standard", null, minutes(60)), false))
			.withMessageContaining("ledger.pay-book/standard/3")
			.withMessageContaining("cleaning.standard");
	}

	// --- Paid time ---

	@Test
	void paidTimeIsTheElapsedTimeBetweenInstantsAcrossADaylightSavingChange() {
		// 01:00 to 04:00 local time in Berlin on the night clocks go forward is two real hours.
		Instant start = Instant.parse("2031-03-30T00:00:00Z");
		Instant end = Instant.parse("2031-03-30T02:00:00Z");
		assertThat(start.atZone(ZoneId.of("Europe/Berlin")).getHour()).isEqualTo(1);
		assertThat(end.atZone(ZoneId.of("Europe/Berlin")).getHour()).isEqualTo(4);

		PayResult pay = evaluate(ETB_MIXED, PayFacts.of(ASSIGNMENT, OCCURRENCE, "cleaning.standard", "cleaner", null,
				start, end,
				ZoneId.of("Europe/Berlin"), PayOutcome.COMPLETED), false);

		assertThat(pay.lines().getFirst().paidTime()).isEqualTo(Duration.ofHours(2));
		assertThat(pay.total()).isEqualTo(etb("120.00"));
	}

	@Test
	void paidTimeRoundsWithTheConfiguredStepAndMode() {
		PaidTime quarterUp = new PaidTime(Duration.ofMinutes(15), RoundingMode.UP);
		PaidTime quarterDown = new PaidTime(Duration.ofMinutes(15), RoundingMode.DOWN);
		PaidTime quarterHalfUp = new PaidTime(Duration.ofMinutes(15), RoundingMode.HALF_UP);
		PaidTime minuteDown = new PaidTime(Duration.ofMinutes(1), RoundingMode.DOWN);

		assertThat(PayCalculator.paidTime(Duration.ofMinutes(121), quarterUp)).isEqualTo(Duration.ofMinutes(135));
		assertThat(PayCalculator.paidTime(Duration.ofMinutes(134), quarterDown)).isEqualTo(Duration.ofMinutes(120));
		assertThat(PayCalculator.paidTime(Duration.ofSeconds(127 * 60 + 30), quarterHalfUp))
			.isEqualTo(Duration.ofMinutes(135));
		assertThat(PayCalculator.paidTime(Duration.ofSeconds(127 * 60 + 29), quarterHalfUp))
			.isEqualTo(Duration.ofMinutes(120));
		assertThat(PayCalculator.paidTime(Duration.ofSeconds(80 * 60 + 59).plusNanos(999), minuteDown))
			.isEqualTo(Duration.ofMinutes(80));
		assertThat(PayCalculator.paidTime(Duration.ofMinutes(120), quarterUp)).isEqualTo(Duration.ofMinutes(120));
	}

	// --- Holiday, allowances and late cancellation ---

	@Test
	void onAHolidayTheMultiplierAddsAPremiumOnTheBasePayOnly() {
		PayResult pay = evaluate(ETB_HOURLY, completed("cleaning.standard", null, minutes(127)), true);

		assertThat(pay.holiday()).isTrue();
		assertThat(pay.lines()).extracting(PayLine::ruleId)
			.containsExactly("standard-hourly", "public-holiday", "transport");
		PayLine premium = pay.lines().get(1);
		assertThat(premium.basis()).isEqualTo(etb("135.00"));
		assertThat(premium.factor()).isEqualByComparingTo("1.5");
		assertThat(premium.amount()).isEqualTo(etb("67.50"));
		assertThat(pay.lines().get(2).amount()).isEqualTo(etb("40.00"));
		assertThat(pay.total()).isEqualTo(etb("242.50"));
	}

	@Test
	void aHolidayMultiplierAppliesOnlyWhenItsConditionsMatch() {
		PayResult hourly = evaluate(ETB_MIXED, completed("cleaning.standard", null, minutes(60)), true);
		PayResult shift = evaluate(ETB_MIXED, completed("placement.live-out", null, minutes(9 * 60)), true);

		assertThat(hourly.lines()).extracting(PayLine::type).containsExactly(PayRuleType.HOURLY_RATE);
		assertThat(shift.lines()).extracting(PayLine::type)
			.containsExactly(PayRuleType.SHIFT_RATE, PayRuleType.HOLIDAY_MULTIPLIER);
		assertThat(shift.total()).isEqualTo(etb("900.00"));
	}

	@Test
	void everyMatchingAllowanceAppliesInThePayBooksOrder() {
		PayResult deep = evaluate(ETB_HOURLY, completed("cleaning.deep", null, minutes(60)), false);

		assertThat(deep.lines()).extracting(PayLine::ruleId)
			.containsExactly("standard-hourly", "transport", "deep-clean-kit");
		assertThat(deep.lines().get(2).amount()).isEqualTo(etb("25.00"));
		assertThat(deep.total()).isEqualTo(etb("125.00"));
	}

	@Test
	void aLateCancellationPaysTheShareOfTheBasePayForTheScheduledPeriod() {
		PayResult pay = evaluate(ETB_HOURLY, lateCancelled("cleaning.standard", minutes(180)), false);

		assertThat(pay.outcome()).isEqualTo(PayOutcome.LATE_CANCELLED);
		assertThat(pay.lines()).singleElement().satisfies(line -> {
			assertThat(line.ruleId()).isEqualTo("late-cancellation");
			assertThat(line.basis()).isEqualTo(etb("180.00"));
			assertThat(line.factor()).isEqualByComparingTo("50");
			assertThat(line.amount()).isEqualTo(etb("90.00"));
		});
		assertThat(pay.total()).isEqualTo(etb("90.00"));
	}

	@Test
	void aLateCancellationShareOfBasePayIncludesTheHolidayPremium() {
		PayResult pay = evaluate(ETB_HOURLY, lateCancelled("cleaning.standard", minutes(180)), true);

		assertThat(pay.lines().getFirst().basis()).isEqualTo(etb("270.00"));
		assertThat(pay.total()).isEqualTo(etb("135.00"));
	}

	@Test
	void aLateCancellationShareCanIncludeAllowances() {
		PayResult pay = evaluate(ETB_COMMISSION,
				lateCancelled("cleaning.standard", minutes(120)).withCommissionableAmount(etb("1250.00")), false);

		// (1250.00 x 80 % + 40.00) x 50 %.
		assertThat(pay.lines().getFirst().basis()).isEqualTo(etb("1040.00"));
		assertThat(pay.total()).isEqualTo(etb("520.00"));
	}

	@Test
	void aLateCancellationWithoutAShareRuleIsRefused() {
		String withoutShare = ETB_MIXED.replace(",\n   {\"id\": \"late-cancellation\", \"type\": "
				+ "\"LATE_CANCELLATION_SHARE\", \"percent\": \"25\",\n    \"basis\": \"BASE_PAY_AND_ALLOWANCES\"}", "");
		assertThat(withoutShare).isNotEqualTo(ETB_MIXED);

		assertThatExceptionOfType(NoApplicablePayRuleException.class)
			.isThrownBy(() -> evaluate(withoutShare, lateCancelled("cleaning.standard", minutes(60)), false))
			.withMessageContaining("late-cancellation share");
	}

	// --- Money ---

	@Test
	void ugandanShillingsHaveNoMinorUnits() {
		// 80 minutes paid (80 min 59 s rounded down per minute): 3500 x 4800 s / 3600 = 4666.67, half up to 4667.
		Instant start = Instant.parse("2031-03-04T06:00:00Z");
		PayFacts facts = PayFacts.of(ASSIGNMENT, OCCURRENCE, "cleaning.standard", "cleaner", null, start,
				start.plusSeconds(80 * 60 + 59), KAMPALA, PayOutcome.COMPLETED);

		PayResult pay = evaluate(UGX_HOURLY, facts, false);

		assertThat(pay.lines().getFirst().amount()).isEqualTo(Money.of("4667", "UGX"));
		assertThat(pay.total()).isEqualTo(Money.of("6667", "UGX"));
		assertThat(pay.total().amount().scale()).isZero();
		assertThat(pay.lines()).allSatisfy(line -> assertThat(line.amount().amount().scale()).isZero());
	}

	@Test
	void everyComputedLineIsRoundedToTheIncrementAndThePremiumIsOnTheRoundedBase() {
		// Illustrative: rounding to whole 5 birr. 63.00 for an hour is 65 (12.6 steps, half up to 13);
		// the premium is 65 x 0.5 = 32.5, half up to 35. One rounding of 63 x 1.5 = 94.5 would give 95.
		String toFiveBirr = """
				{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "5"},
				 "paidTime": {"step": "PT1M", "mode": "DOWN"},
				 "rules": [
				   {"id": "hourly", "type": "HOURLY_RATE", "rate": "63.00"},
				   {"id": "public-holiday", "type": "HOLIDAY_MULTIPLIER", "multiplier": "1.5"},
				   {"id": "transport", "type": "ALLOWANCE", "amount": "15.00"}]}
				""";

		PayResult pay = evaluate(toFiveBirr, completed("cleaning.standard", null, minutes(60)), true);

		assertThat(pay.lines()).extracting(PayLine::amount)
			.containsExactly(etb("65.00"), etb("35.00"), etb("15.00"));
		assertThat(pay.total()).isEqualTo(etb("115.00"));
		assertThat(pay.lines()).allSatisfy(line -> assertThat(line.amount().amount().remainder(new BigDecimal("5")))
			.isEqualByComparingTo("0"));
	}

	@Test
	void aRoundingTieFollowsTheConfiguredMode() {
		// Illustrative: 60.02 an hour for 15 minutes is exactly 15.005.
		String halfUp = """
				{"currency": "ETB", "rounding": {"mode": "HALF_UP", "increment": "0.01"},
				 "paidTime": {"step": "PT15M", "mode": "UP"},
				 "rules": [{"id": "hourly", "type": "HOURLY_RATE", "rate": "60.02"}]}
				""";

		PayFacts quarter = completed("cleaning.standard", null, minutes(15));
		assertThat(evaluate(halfUp, quarter, false).total()).isEqualTo(etb("15.01"));
		assertThat(evaluate(halfUp.replace("HALF_UP", "HALF_EVEN"), quarter, false).total()).isEqualTo(etb("15.00"));
		assertThat(evaluate(halfUp.replace("HALF_UP", "DOWN"), quarter, false).total()).isEqualTo(etb("15.00"));
	}

	@Test
	void aPeriodLongerThanTheLimitIsRefused() {
		PayFacts oneDay = completed("cleaning.standard", null, Duration.ofHours(24));
		PayFacts longer = completed("cleaning.standard", null, Duration.ofHours(24).plusSeconds(1));

		assertThat(evaluate(ETB_HOURLY, oneDay, false).total()).isEqualTo(etb("1480.00"));
		assertThatExceptionOfType(WorkPeriodTooLongException.class)
			.isThrownBy(() -> evaluate(ETB_HOURLY, longer, false))
			.withMessageContaining("PT24H");
	}

	@Test
	void theResultNamesTheOccurrenceAndTheLocalWorkDate() {
		// 00:30 on 1 May in Addis Ababa is still 30 April in UTC.
		Instant start = Instant.parse("2031-04-30T21:30:00Z");
		PayResult pay = evaluate(ETB_HOURLY, PayFacts.of(ASSIGNMENT, OCCURRENCE, "cleaning.standard", "cleaner", null,
				start, start.plusSeconds(3600), ADDIS_ABABA, PayOutcome.COMPLETED), true);

		assertThat(pay.occurrenceId()).isEqualTo(OCCURRENCE);
		assertThat(pay.workDate()).isEqualTo(java.time.LocalDate.of(2031, 5, 1));
		assertThat(pay.payBook()).isEqualTo(IllustrativePayBooks.VERSION);
	}

	@Test
	void theSameFactsAlwaysGiveTheSamePay() {
		PayFacts facts = completed("cleaning.deep", "level-2", minutes(97));

		assertThat(evaluate(ETB_HOURLY, facts, true)).isEqualTo(evaluate(ETB_HOURLY, facts, true));
	}

	static PayFacts completed(String jobType, @Nullable String level, Duration worked) {
		return PayFacts.of(ASSIGNMENT, OCCURRENCE, jobType, "cleaner", level, NINE, NINE.plus(worked), ADDIS_ABABA,
				PayOutcome.COMPLETED);
	}

	static PayFacts lateCancelled(String jobType, Duration scheduled) {
		return PayFacts.of(ASSIGNMENT, OCCURRENCE, jobType, "cleaner", null, NINE, NINE.plus(scheduled), ADDIS_ABABA,
				PayOutcome.LATE_CANCELLED);
	}

	static Duration minutes(long minutes) {
		return Duration.ofMinutes(minutes);
	}

	static Money etb(String amount) {
		return Money.of(new BigDecimal(amount), "ETB");
	}

}
