package com.homeservice.api.scheduling.policy;

import static com.homeservice.api.scheduling.policy.IllustrativePolicies.ETB;
import static com.homeservice.api.scheduling.policy.IllustrativePolicies.UGX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigVersionRef;
import com.homeservice.api.shared.money.CurrencyMismatchException;
import com.homeservice.api.shared.money.Money;

/**
 * The notice-tier rules of cancellation and rescheduling policies, as pure functions, with the
 * illustrative policies of {@link IllustrativePolicies}.
 */
class NoticeChargePolicyTests {

	static final PolicyVersion VERSION = new PolicyVersion(
			new ConfigVersionRef(PolicyKind.CANCELLATION.typeName(), "cleaning.deep", 1), "illustrative-hash");

	/** A visit at 09:00 in Addis Ababa. */
	static final Instant START = Instant.parse("2030-03-10T06:00:00Z");

	static final Money PRICE = Money.of("1250.00", "ETB");

	// --- Done when: a cancellation 23 and 25 hours before a visit matches the configured rule ---

	@Test
	void cancelling25HoursBeforeAVisitIsFree() {
		NoticeChargeQuote quote = cancel(START.minus(Duration.ofHours(25)), PRICE);

		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FREE);
		assertThat(quote.fee()).isEqualTo(Money.zero("ETB"));
		assertThat(quote.fee().amount().scale()).isEqualTo(2);
		assertThat(quote.tierMinNotice()).isEqualTo(Duration.ofHours(24));
		assertThat(quote.notice()).isEqualTo(Duration.ofHours(25));
		assertThat(quote.providerCompensated()).isFalse();
		assertThat(quote.policy()).isEqualTo(VERSION);
	}

	@Test
	void cancelling23HoursBeforeAVisitCostsTheConfiguredPercentageAndCompensatesTheProvider() {
		NoticeChargeQuote quote = cancel(START.minus(Duration.ofHours(23)), PRICE);

		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(quote.fee()).isEqualTo(Money.of("625.00", "ETB"));
		assertThat(quote.fee().amount().toPlainString()).isEqualTo("625.00");
		assertThat(quote.tierMinNotice()).isEqualTo(Duration.ZERO);
		assertThat(quote.providerCompensated()).isTrue();
		assertThat(quote.evaluatedAt()).isEqualTo(START.minus(Duration.ofHours(23)));
	}

	// --- The boundary, both sides ---

	@Test
	void exactly24HoursBeforeGetsThe24HourTier() {
		NoticeChargeQuote quote = cancel(START.minus(Duration.ofHours(24)), PRICE);

		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FREE);
		assertThat(quote.tierMinNotice()).isEqualTo(Duration.ofHours(24));
	}

	@Test
	void oneNanosecondUnder24HoursGetsTheNextTier() {
		NoticeChargeQuote quote = cancel(START.minus(Duration.ofHours(24)).plusNanos(1), PRICE);

		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(quote.tierMinNotice()).isEqualTo(Duration.ZERO);
	}

	@Test
	void atTheStartTheLastTierStillApplies() {
		NoticeChargeQuote quote = cancel(START, PRICE);

		assertThat(quote.afterStart()).isFalse();
		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FEE);
	}

	@Test
	void onceTheStartHasPassedTheAfterStartRuleApplies() {
		NoticeChargeQuote quote = cancel(START.plusNanos(1), PRICE);

		assertThat(quote.afterStart()).isTrue();
		assertThat(quote.tierMinNotice()).isNull();
		assertThat(quote.notice()).isNegative();
		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.NOT_ALLOWED);
		assertThat(quote.outcome().allowed()).isFalse();
		assertThat(quote.fee()).isNull();
		assertThat(quote.providerCompensated()).isFalse();
	}

	// --- Money ---

	@Test
	void aPercentageIsRoundedOnceWithThePolicysRoundingMode() {
		Money price = Money.of("99.99", "ETB");
		Instant late = START.minus(Duration.ofHours(1));

		// 50% of 99.99 is exactly 49.995.
		assertThat(cancel(late, price).fee()).isEqualTo(Money.of("50.00", "ETB"));
		NoticeChargePolicy halfDown = policy(IllustrativePolicies.CANCELLATION_JSON.replace("HALF_UP", "HALF_DOWN"));
		assertThat(halfDown.evaluate(VERSION, START, late, price, ETB).fee()).isEqualTo(Money.of("49.99", "ETB"));
	}

	@Test
	void aPercentageIsRoundedToThePolicysIncrement() {
		NoticeChargePolicy wholeBirr = policy(
				IllustrativePolicies.CANCELLATION_JSON.replace("\"increment\": \"0.01\"", "\"increment\": \"1\""));

		NoticeChargeQuote quote = wholeBirr.evaluate(VERSION, START, START.minus(Duration.ofHours(1)),
				Money.of("99.00", "ETB"), ETB);

		assertThat(quote.fee().amount().toPlainString()).isEqualTo("50.00");
	}

	@Test
	void aZeroDecimalCurrencyGetsNoMinorUnits() {
		NoticeChargePolicy ugx = policy(IllustrativePolicies.CANCELLATION_JSON.replace("ETB", "UGX")
			.replace("\"increment\": \"0.01\"", "\"increment\": \"1\""));

		NoticeChargeQuote quote = ugx.evaluate(VERSION, START, START.minus(Duration.ofHours(1)),
				Money.of("85001", "UGX"), UGX);

		assertThat(quote.fee().amount().toPlainString()).isEqualTo("42501");
	}

	@Test
	void aFixedFeeIsReturnedAtTheCurrencysPrecision() {
		NoticeChargeQuote quote = IllustrativePolicies.rescheduling()
			.evaluate(VERSION, START, START.minus(Duration.ofHours(5)), PRICE, ETB);

		assertThat(quote.outcome()).isEqualTo(ChargeOutcome.FEE);
		assertThat(quote.fee().amount().toPlainString()).isEqualTo("150.00");
		assertThat(quote.tierMinNotice()).isEqualTo(Duration.ZERO);
	}

	@Test
	void aPriceInAnotherCurrencyIsRefused() {
		assertThatExceptionOfType(CurrencyMismatchException.class)
			.isThrownBy(() -> cancel(START.minus(Duration.ofHours(23)), Money.of("85000", "UGX")));
	}

	@Test
	void aNegativePriceIsRefused() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> cancel(START.minus(Duration.ofHours(23)), Money.of("-1.00", "ETB")));
	}

	@Test
	void aFixedFeeFinerThanTheCurrencyIsRefusedWhenEvaluated() {
		NoticeChargePolicy ugx = policy(IllustrativePolicies.RESCHEDULING_JSON.replace("ETB", "UGX")
			.replace("\"increment\": \"0.01\"", "\"increment\": \"1\"")
			.replace("150.00", "150.50"));

		assertThatExceptionOfType(InvalidPolicyException.class)
			.isThrownBy(() -> ugx.evaluate(VERSION, START, START.minus(Duration.ofHours(1)), Money.of("85000", "UGX"),
					UGX))
			.satisfies(ex -> assertThat(ex.problems()).singleElement().asString().contains("decimal places"));
	}

	@Test
	void aRoundingStepFinerThanTheCurrencyIsRefusedWhenEvaluated() {
		NoticeChargePolicy ugx = policy(IllustrativePolicies.CANCELLATION_JSON.replace("ETB", "UGX"));

		assertThatExceptionOfType(InvalidPolicyException.class)
			.isThrownBy(() -> ugx.evaluate(VERSION, START, START.minus(Duration.ofHours(1)), Money.of("85000", "UGX"),
					UGX))
			.satisfies(ex -> assertThat(ex.problems()).singleElement().asString().startsWith("/rounding/increment"));
	}

	private static NoticeChargeQuote cancel(Instant now, Money price) {
		return IllustrativePolicies.cancellation().evaluate(VERSION, START, now, price, ETB);
	}

	private static NoticeChargePolicy policy(String json) {
		return PolicyContent.noticeCharge(IllustrativePolicies.content(json), "test");
	}

}
