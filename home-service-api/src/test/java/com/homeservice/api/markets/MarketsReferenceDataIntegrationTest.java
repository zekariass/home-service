package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;
import com.homeservice.api.shared.money.CurrencyDefinition;
import com.homeservice.api.shared.money.CurrencyDefinitions;
import com.homeservice.api.shared.money.Money;
import com.homeservice.api.shared.money.MoneyRounding;
import com.homeservice.api.shared.money.UnknownCurrencyException;

/**
 * The seeded platform reference data and launch configuration (Design §13.2, §13.3), read
 * through the module's published API and the shared kernel's {@link CurrencyDefinitions}.
 */
@IntegrationTest
class MarketsReferenceDataIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	@Autowired
	MarketService markets;

	@Autowired
	CurrencyDefinitions currencies;

	@Autowired
	JdbcClient jdbc;

	@Test
	void currencyExponentsComeFromTheCurrencyTable() {
		assertThat(currencies.require("ETB")).isEqualTo(new CurrencyDefinition("ETB", 2));
		assertThat(currencies.require("UGX")).isEqualTo(new CurrencyDefinition("UGX", 0));
		assertThat(currencies.require("USD")).isEqualTo(new CurrencyDefinition("USD", 2));
		assertThat(currencies.require("KWD")).isEqualTo(new CurrencyDefinition("KWD", 3));
		assertThat(currencies.require("JPY")).isEqualTo(new CurrencyDefinition("JPY", 0));
		assertThat(currencies.find("XAU")).isEmpty();
		assertThatThrownBy(() -> currencies.require("XXX")).isInstanceOf(UnknownCurrencyException.class);
	}

	/** Plan P0.05: UGX amounts never show minor units and ETB keeps 2 decimals. */
	@Test
	void withTheConfiguredExponentsUgxHasNoMinorUnitsAndEtbHasTwoDecimals() {
		CurrencyDefinition birr = currencies.require("ETB");
		CurrencyDefinition shilling = currencies.require("UGX");

		assertThat(Money.of("1250", "ETB").toCurrencyPrecision(birr).amount().toPlainString()).isEqualTo("1250.00");
		assertThat(Money.of("1249.5", "ETB")
			.round(MoneyRounding.toIncrement(birr, BigDecimal.ONE, RoundingMode.HALF_UP))
			.amount()
			.toPlainString()).isEqualTo("1250.00");
		assertThat(Money.of("85000.00", "UGX").toCurrencyPrecision(shilling).amount().toPlainString()).isEqualTo("85000");
		assertThat(Money.of("85049.75", "UGX")
			.round(MoneyRounding.toMinorUnit(shilling, RoundingMode.HALF_UP))
			.amount()
			.toPlainString()).isEqualTo("85050");
		assertThat(Money.of("85049.75", "UGX")
			.round(MoneyRounding.toIncrement(shilling, new BigDecimal("100"), RoundingMode.HALF_UP))
			.amount()
			.toPlainString()).isEqualTo("85000");
		assertThat(Money.of("85000.5", "UGX").isAlignedTo(shilling)).isFalse();
	}

	@Test
	void onlyEthiopiaIsActiveAtLaunch() {
		List<MarketView> active = markets.findActiveMarkets();

		assertThat(active).extracting(MarketView::code).containsExactly("ET");
		MarketView ethiopia = active.getFirst();
		assertThat(ethiopia.name()).isEqualTo("Ethiopia");
		assertThat(ethiopia.defaultCurrency()).isEqualTo(new CurrencyView("ETB", 2, "Ethiopian Birr"));
		assertThat(ethiopia.languages()).containsExactly(new LanguageView("am", "Amharic", "Ethi"),
				new LanguageView("en", "English", "Latn"));
		assertThat(ethiopia.timeZone()).isEqualTo(ZoneId.of("Africa/Addis_Ababa"));
		assertThat(MarketScope.call(ethiopia.id(), () -> markets.findActiveCities())).extracting(CityView::name)
			.containsExactly("Addis Ababa");
	}

	@Test
	void ugandaIsConfiguredButInactive() {
		Map<String, Object> uganda = jdbc
			.sql("select default_currency_code, time_zone, active from markets where code = 'UG'")
			.query()
			.singleRow();
		List<String> languages = jdbc.sql("""
				select language_code from market_languages ml join markets m on m.id = ml.market_id
				where m.code = 'UG'""").query(String.class).list();

		assertThat(uganda).containsEntry("default_currency_code", "UGX")
			.containsEntry("time_zone", "Africa/Kampala")
			.containsEntry("active", false);
		assertThat(languages).containsExactly("en");
		assertThatThrownBy(() -> markets.getActiveMarket("UG")).isInstanceOf(MarketNotFoundException.class);
	}

	/** The published lookup finds a market being set up, so modules can validate its configuration. */
	@Test
	void anInactiveMarketIsFoundByIdAndAsTheCurrentMarket() {
		MarketView expected = new MarketView(UGANDA, "UG", "Uganda", new CurrencyView("UGX", 0, "Ugandan Shilling"),
				List.of(new LanguageView("en", "English", "Latn")), ZoneId.of("Africa/Kampala"), false);

		assertThat(markets.findMarket(UGANDA)).contains(expected);
		assertThat(MarketScope.call(UGANDA, () -> markets.currentMarket())).isEqualTo(expected);
		assertThat(MarketScope.call(ETHIOPIA, () -> markets.findMarket(UGANDA))).contains(expected);
		assertThat(MarketScope.call(ETHIOPIA, () -> markets.currentMarket()).code()).isEqualTo("ET");
	}

	@Test
	void anUnknownMarketIdIsNotFoundAndTheCurrentMarketNeedsAScope() {
		assertThat(markets.findMarket(UuidV7.next())).isEmpty();
		assertThatThrownBy(() -> markets.currentMarket()).isInstanceOf(MarketScopeRequiredException.class);
	}

	@Test
	void languagesCarryTheirScript() {
		Map<String, String> scripts = jdbc.sql("select code, script from languages")
			.query((rs, row) -> Map.entry(rs.getString("code"), rs.getString("script")))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));

		assertThat(scripts).containsExactlyInAnyOrderEntriesOf(Map.of("am", "Ethi", "en", "Latn", "om", "Latn", "ti",
				"Ethi", "lg", "Latn", "sw", "Latn"));
	}

	@Test
	void seededIdsAreUuidV7AndEveryTimeZoneIsAValidIanaZone() {
		// Only the seeded markets: market set-up tests create markets, which cannot be deleted.
		String seeded = "(select id from markets where code in ('ET', 'UG'))";
		List<UUID> ids = jdbc.sql("select id from markets where id in " + seeded
				+ " union all select id from cities where market_id in " + seeded).query(UUID.class).list();
		List<String> zones = jdbc.sql("select time_zone from markets union all select time_zone from cities")
			.query(String.class)
			.list();

		assertThat(ids).hasSize(4).allSatisfy(id -> assertThat(UuidV7.isVersion7(id)).isTrue());
		assertThat(zones).allSatisfy(zone -> assertThat(ZoneId.getAvailableZoneIds()).contains(zone));
	}

}
