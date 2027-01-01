package com.homeservice.api.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.Money;

/**
 * The per-market withholding and hold. The rates and periods here are test values, not business
 * rules: every real market uses the illustrative placeholder until the owner decides.
 */
class LedgerPolicyTests {

	private static final CurrencyDefinition ETB = new CurrencyDefinition("ETB", 2);

	private static final CurrencyDefinition UGX = new CurrencyDefinition("UGX", 0);

	private static final Instant COMPLETED = Instant.parse("2026-12-20T15:30:00Z");

	@Test
	void theIllustrativePlaceholderWithholdsNothingAndHoldsForThreeDays() {
		LedgerPolicy policy = LedgerPolicy.ILLUSTRATIVE;

		assertThat(policy.withholdingOn(Money.of("1250.00", "ETB"), ETB)).isEqualTo(Money.zero("ETB"));
		// ILLUSTRATIVE (ledger.yaml Q1): three days, at least support's illustrative 48-hour claim window.
		assertThat(policy.earningsHoldPeriod()).isEqualTo(Duration.ofDays(3));
		assertThat(policy.earningsHoldPeriod()).isGreaterThanOrEqualTo(Duration.ofHours(48));
		assertThat(policy.availableAt(COMPLETED)).isEqualTo(Instant.parse("2026-12-23T15:30:00Z"));
		assertThat(policy.payStatementPeriod()).isEqualTo(PayStatementPeriod.CALENDAR_MONTH);
	}

	@Test
	void withholdingIsTheRateTimesGrossRoundedOnceToTheMinorUnit() {
		LedgerPolicy policy = new LedgerPolicy(new BigDecimal("0.02"), RoundingMode.HALF_UP, Duration.ofDays(3));

		// 2% of 99.99 is 1.9998, rounded half up to 2.00.
		assertThat(policy.withholdingOn(Money.of("99.99", "ETB"), ETB)).isEqualTo(Money.of("2.00", "ETB"));
		// 2% of 12.25 is 0.245; HALF_UP gives 0.25, HALF_EVEN would give 0.24.
		assertThat(policy.withholdingOn(Money.of("12.25", "ETB"), ETB)).isEqualTo(Money.of("0.25", "ETB"));
		assertThat(new LedgerPolicy(new BigDecimal("0.02"), RoundingMode.HALF_EVEN, Duration.ZERO)
			.withholdingOn(Money.of("12.25", "ETB"), ETB)).isEqualTo(Money.of("0.24", "ETB"));
		// UGX has no minor unit: 2% of 85,025 is 1,700.5, rounded to 1,701.
		assertThat(policy.withholdingOn(Money.of("85025", "UGX"), UGX)).isEqualTo(Money.of("1701", "UGX"));
		assertThat(policy.availableAt(COMPLETED)).isEqualTo(Instant.parse("2026-12-23T15:30:00Z"));
	}

	@Test
	void invalidPoliciesAreRefused() {
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new LedgerPolicy(new BigDecimal("0.02"), null, Duration.ZERO))
			.withMessage("A withholding rate above zero needs a rounding mode: there is no default rounding");
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new LedgerPolicy(BigDecimal.ONE, RoundingMode.HALF_UP, Duration.ZERO));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new LedgerPolicy(new BigDecimal("-0.01"), RoundingMode.HALF_UP, Duration.ZERO));
		assertThatIllegalArgumentException()
			.isThrownBy(() -> new LedgerPolicy(BigDecimal.ZERO, null, Duration.ofHours(-1)));
	}

	@Test
	void aMarketWithoutSettingsUsesThePlaceholderAndMissingSettingsFallBackToIt() {
		UUID configured = UuidV7.next();
		LedgerProperties properties = new LedgerProperties(
				Map.of(configured, new LedgerProperties.Market(null, null, Duration.ofDays(7), null)));

		assertThat(new LedgerProperties(null).policyFor(UuidV7.next())).isEqualTo(LedgerPolicy.ILLUSTRATIVE);
		assertThat(properties.policyFor(UuidV7.next())).isEqualTo(LedgerPolicy.ILLUSTRATIVE);
		assertThat(properties.policyFor(configured))
			.isEqualTo(new LedgerPolicy(BigDecimal.ZERO, null, Duration.ofDays(7), PayStatementPeriod.CALENDAR_MONTH));
	}

	@Test
	void anInvalidMarketSettingFailsWhenThePropertiesAreBound() {
		assertThatIllegalArgumentException().isThrownBy(() -> new LedgerProperties(
				Map.of(UuidV7.next(), new LedgerProperties.Market(new BigDecimal("0.05"), null, null, null))));
	}

}
