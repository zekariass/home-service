package com.homeservice.api.promotions;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.RoundingMode;
import java.time.Duration;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.homeservice.api.markets.CurrencyView;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/**
 * The promotions settings refuse to start with a minimum amount to pay or a goodwill approval
 * threshold that is not positive or has more decimals than the market's currency allows, or a
 * service credit period out of bounds (promotions.yaml CONFIGURATION). Every value is
 * illustrative (Design §5.2).
 */
class PromotionsPropertiesTests {

	/** Two decimals, as the seeded ETB; no decimals, as the seeded UGX. */
	static final CurrencyDefinitions CURRENCIES = code -> Optional
		.of(new CurrencyDefinition(code, code.equals("UGX") ? 0 : 2));

	@ParameterizedTest
	@ValueSource(strings = { "0", "0.00", "0.0000" })
	void aMinimumAmountToPayThatIsNotPositiveIsRefused(String minimum) {
		assertThatThrownBy(() -> properties(Map.of("ET", settings(minimum))))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("ET.minimum-amount-to-pay must be positive");
	}

	@Test
	void aMinimumAmountToPayThatIsNotAPlainAmountIsRefused() {
		assertThatThrownBy(() -> properties(Map.of("ET", settings("-1.00"))))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("must be a plain decimal amount");
	}

	@Test
	void aMinimumWithMoreDecimalsThanTheMarketsCurrencyIsRefused() {
		PromotionsProperties twoDecimals = properties(Map.of("ET", settings("1.005")));
		PromotionsProperties noDecimals = properties(Map.of("UG", settings("0.5")));

		assertThatThrownBy(() -> twoDecimals.checkCurrencies(List.of(market("ET", "ETB", 2)), CURRENCIES))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("ET.minimum-amount-to-pay 1.005 has more decimals than ETB allows (2)");
		assertThatThrownBy(() -> noDecimals.checkCurrencies(List.of(market("UG", "UGX", 0)), CURRENCIES))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("UG.minimum-amount-to-pay 0.5 has more decimals than UGX allows (0)");
	}

	@Test
	void aMinimumAtTheCurrencysDecimalsAndAMarketWithoutSettingsPass() {
		PromotionsProperties properties = properties(Map.of("ET", settings("1.00"), "UG", settings("1")));

		assertThatCode(() -> properties.checkCurrencies(
				List.of(market("ET", "ETB", 2), market("UG", "UGX", 0), market("KE", "KES", 2)), CURRENCIES))
			.doesNotThrowAnyException();
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "0.00", "-5", "five" })
	void aGoodwillApprovalThresholdThatIsNotAPositiveAmountIsRefused(String threshold) {
		assertThatThrownBy(() -> properties(Map.of("ET", settings("1.00", threshold, 90))))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("ET.goodwill-approval-threshold must be a positive plain decimal amount");
	}

	@Test
	void aGoodwillApprovalThresholdWithMoreDecimalsThanTheCurrencyIsRefused() {
		PromotionsProperties noDecimals = properties(Map.of("UG", settings("1", "500.50", 90)));

		assertThatThrownBy(() -> noDecimals.checkCurrencies(List.of(market("UG", "UGX", 0)), CURRENCIES))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("UG.goodwill-approval-threshold 500.50 has more decimals than UGX allows (0)");
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, -1, 3651 })
	void aServiceCreditPeriodOutOfBoundsIsRefused(int days) {
		assertThatThrownBy(() -> properties(Map.of("ET", settings("1.00", "500", days))))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("the service credit periods in days must be 1 to 3650");
	}

	private static PromotionsProperties properties(Map<String, PromotionsProperties.Market> markets) {
		return new PromotionsProperties(null, null, null, null, Duration.ofHours(24), markets);
	}

	private static PromotionsProperties.Market settings(String minimum) {
		return settings(minimum, "500", 90);
	}

	private static PromotionsProperties.Market settings(String minimum, String threshold, int days) {
		return new PromotionsProperties.Market(Duration.ofMinutes(30), 1, minimum, RoundingMode.DOWN, 10, true, days, 90,
				threshold, 7, 365);
	}

	private static MarketView market(String code, String currency, int exponent) {
		UUID id = UuidV7.next();
		return new MarketView(id, code, "Test market " + code, new CurrencyView(currency, exponent, currency),
				List.of(new LanguageView("en", "English", "Latn")), ZoneId.of("UTC"), true);
	}

}
