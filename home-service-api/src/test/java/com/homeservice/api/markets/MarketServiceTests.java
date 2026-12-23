package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.homeservice.api.markets.persistence.CityEntity;
import com.homeservice.api.markets.persistence.CityRepository;
import com.homeservice.api.markets.persistence.CurrencyEntity;
import com.homeservice.api.markets.persistence.LanguageEntity;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.shared.market.MarketScope;

/** The service's own logic, with the repositories mocked: mapping, not-found and market scoping. */
class MarketServiceTests {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID ADDIS_ABABA = UUID.fromString("01a2a257-e902-720c-ae6b-21560f08ddbf");

	private final MarketRepository markets = mock();

	private final CityRepository cities = mock();

	private final MarketService service = new MarketService(markets, cities);

	@Test
	void anActiveMarketIsMappedToItsView() {
		MarketEntity ethiopia = ethiopia();
		given(markets.findByCodeAndActiveTrue("ET")).willReturn(Optional.of(ethiopia));

		MarketView view = service.getActiveMarket("ET");

		assertThat(view).isEqualTo(new MarketView(ETHIOPIA, "ET", "Ethiopia", new CurrencyView("ETB", 2, "Ethiopian Birr"),
				List.of(new LanguageView("am", "Amharic", "Ethi"), new LanguageView("en", "English", "Latn")),
				ZoneId.of("Africa/Addis_Ababa"), true));
		assertThat(view.defaultCurrency().toDefinition().exponent()).isEqualTo(2);
	}

	@Test
	void anUnknownOrInactiveMarketIsNotFound() {
		given(markets.findByCodeAndActiveTrue("UG")).willReturn(Optional.empty());

		assertThatThrownBy(() -> service.getActiveMarket("UG")).isInstanceOf(MarketNotFoundException.class)
			.hasMessageContaining("UG");
	}

	@Test
	void citiesAreReadInsideTheMarketsScope() {
		given(markets.findActiveIdByCode("ET")).willReturn(Optional.of(ETHIOPIA));
		AtomicReference<Optional<UUID>> scopeDuringQuery = new AtomicReference<>();
		CityEntity addis = city(ADDIS_ABABA, "Addis Ababa");
		given(cities.findByActiveTrueOrderByName()).willAnswer(invocation -> {
			scopeDuringQuery.set(MarketScope.current());
			return List.of(addis);
		});

		List<CityView> result = service.findActiveCities("ET");

		assertThat(scopeDuringQuery.get()).contains(ETHIOPIA);
		assertThat(MarketScope.current()).isEmpty();
		assertThat(result).containsExactly(
				new CityView(ADDIS_ABABA, ETHIOPIA, "Addis Ababa", ZoneId.of("Africa/Addis_Ababa"), true));
	}

	@Test
	void citiesOfAnUnknownMarketAreNotFoundAndNotQueried() {
		given(markets.findActiveIdByCode("ZZ")).willReturn(Optional.empty());

		assertThatThrownBy(() -> service.findActiveCities("ZZ")).isInstanceOf(MarketNotFoundException.class);
		verify(cities, never()).findByActiveTrueOrderByName();
	}

	private static MarketEntity ethiopia() {
		CurrencyEntity birr = mock();
		given(birr.getCode()).willReturn("ETB");
		given(birr.getExponent()).willReturn(2);
		given(birr.getName()).willReturn("Ethiopian Birr");
		LinkedHashSet<LanguageEntity> languages = new LinkedHashSet<>();
		languages.add(language("am", "Amharic", "Ethi"));
		languages.add(language("en", "English", "Latn"));
		MarketEntity market = mock();
		given(market.getId()).willReturn(ETHIOPIA);
		given(market.getCode()).willReturn("ET");
		given(market.getName()).willReturn("Ethiopia");
		given(market.getDefaultCurrency()).willReturn(birr);
		given(market.getLanguages()).willReturn(languages);
		given(market.getTimeZone()).willReturn(ZoneId.of("Africa/Addis_Ababa"));
		given(market.isActive()).willReturn(true);
		return market;
	}

	private static LanguageEntity language(String code, String name, String script) {
		LanguageEntity language = mock();
		given(language.getCode()).willReturn(code);
		given(language.getName()).willReturn(name);
		given(language.getScript()).willReturn(script);
		return language;
	}

	private static CityEntity city(UUID id, String name) {
		CityEntity city = mock();
		given(city.getId()).willReturn(id);
		given(city.getMarketId()).willReturn(ETHIOPIA);
		given(city.getName()).willReturn(name);
		given(city.getTimeZone()).willReturn(ZoneId.of("Africa/Addis_Ababa"));
		given(city.isActive()).willReturn(true);
		return city;
	}

}
