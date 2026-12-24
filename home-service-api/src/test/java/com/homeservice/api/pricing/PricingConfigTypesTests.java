package com.homeservice.api.pricing;

import static com.homeservice.api.pricing.PriceBookJson.CURRENCIES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.administration.versioning.ConfigContent;
import com.homeservice.api.administration.versioning.ConfigType;
import com.homeservice.api.administration.versioning.InvalidConfigContentException;
import com.homeservice.api.markets.CurrencyView;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.markets.MarketView;
import com.homeservice.api.shared.market.MarketScope;

/** The price book type's validator reads the current market from the markets module. */
class PricingConfigTypesTests {

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	@Test
	void aMarketBeingSetUpIsCheckedAgainstItsOwnCurrencyAndLanguages() {
		MarketService markets = mock(MarketService.class);
		given(markets.findMarket(UGANDA)).willReturn(Optional.of(new MarketView(UGANDA, "UG", "Uganda",
				new CurrencyView("UGX", 0, "Ugandan shilling"), List.of(new LanguageView("en", "English", "Latn")),
				ZoneId.of("Africa/Kampala"), false)));
		ConfigType type = new PricingConfigTypes().priceBookType(CURRENCIES, markets).configType();
		ConfigContent inBirr = ConfigContent.parse(PriceBookReaderTests.labelled("{\"en\": \"Visit\", \"am\": \"ጉብኝት\"}"));

		assertThatExceptionOfType(InvalidConfigContentException.class)
			.isThrownBy(() -> MarketScope.run(UGANDA, () -> type.validate(inBirr)))
			.satisfies(ex -> assertThat(ex.problems()).containsExactlyInAnyOrder(
					"/currency: must be the market's currency, UGX, not ETB",
					"/rules/0/labels/am: is not a language of the market"));
		// Outside a market there is no market currency or language to check.
		type.validate(inBirr);
	}

}
