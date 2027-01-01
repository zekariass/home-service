package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.homeservice.api.markets.persistence.AddressFieldEntity;
import com.homeservice.api.markets.persistence.AddressFieldRepository;
import com.homeservice.api.markets.persistence.CityEntity;
import com.homeservice.api.markets.persistence.CityRepository;
import com.homeservice.api.markets.persistence.CurrencyEntity;
import com.homeservice.api.markets.persistence.IdTypeRepository;
import com.homeservice.api.markets.persistence.LanguageEntity;
import com.homeservice.api.markets.persistence.MarketEntity;
import com.homeservice.api.markets.persistence.MarketRepository;
import com.homeservice.api.markets.persistence.SubCityEntity;
import com.homeservice.api.markets.persistence.SubCityRepository;
import com.homeservice.api.markets.persistence.TranslatedName;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;

/** The service's own logic, with the repositories mocked: mapping, not-found and the market-scope rule. */
class MarketServiceTests {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final UUID ADDIS_ABABA = UUID.fromString("01a2a257-e902-720c-ae6b-21560f08ddbf");

	private final MarketRepository markets = mock();

	private final CityRepository cities = mock();

	private final SubCityRepository subCities = mock();

	private final AddressFieldRepository addressFields = mock();

	private final IdTypeRepository idTypes = mock();

	private final MarketService service = new MarketService(markets, cities, subCities, addressFields, idTypes);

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
	void aMarketBeingSetUpIsFoundByIdWithItsCurrencyAndLanguages() {
		MarketEntity uganda = uganda();
		given(markets.findWithConfigurationById(UGANDA)).willReturn(Optional.of(uganda));

		Optional<MarketView> view = service.findMarket(UGANDA);

		assertThat(view).contains(new MarketView(UGANDA, "UG", "Uganda", new CurrencyView("UGX", 0, "Ugandan Shilling"),
				List.of(new LanguageView("en", "English", "Latn")), ZoneId.of("Africa/Kampala"), false));
	}

	@Test
	void anUnknownMarketIdIsEmpty() {
		UUID unknown = UUID.fromString("01a2a257-e9ff-7000-8000-000000000000");
		given(markets.findWithConfigurationById(unknown)).willReturn(Optional.empty());

		assertThat(service.findMarket(unknown)).isEmpty();
	}

	@Test
	void theCurrentMarketIsTheCallersMarketScopeWhateverItsStatus() {
		MarketEntity uganda = uganda();
		given(markets.findWithConfigurationById(UGANDA)).willReturn(Optional.of(uganda));

		MarketView view = MarketScope.call(UGANDA, () -> service.currentMarket());

		assertThat(view.id()).isEqualTo(UGANDA);
		assertThat(view.active()).isFalse();
		assertThat(view.defaultCurrency().code()).isEqualTo("UGX");
	}

	@Test
	void theCurrentMarketWithoutAMarketScopeIsAProgrammingError() {
		assertThatThrownBy(service::currentMarket).isInstanceOf(MarketScopeRequiredException.class);
		verifyNoInteractions(markets);
	}

	@Test
	void aCurrentMarketIdThatNamesNoMarketIsAProgrammingError() {
		UUID unknown = UUID.fromString("01a2a257-e9ff-7000-8000-000000000000");
		given(markets.findWithConfigurationById(unknown)).willReturn(Optional.empty());

		assertThatThrownBy(() -> MarketScope.call(unknown, () -> service.currentMarket()))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining(unknown.toString());
	}

	@Test
	void citiesAreThoseOfTheCallersMarketScope() {
		CityEntity addis = city(ADDIS_ABABA, "Addis Ababa");
		given(cities.findByActiveTrueOrderByName()).willReturn(List.of(addis));

		List<CityView> result = MarketScope.call(ETHIOPIA, () -> service.findActiveCities());

		assertThat(result).containsExactly(
				new CityView(ADDIS_ABABA, ETHIOPIA, "Addis Ababa", ZoneId.of("Africa/Addis_Ababa"), true, List.of()));
	}

	@Test
	void translatedNamesAreOrderedByLanguage() {
		CityEntity addis = city(ADDIS_ABABA, "Addis Ababa");
		given(addis.getNames()).willReturn(new LinkedHashSet<>(List.of(new TranslatedName("en", "Addis Ababa", false),
				new TranslatedName("am", "አዲስ አበባ", true))));
		given(cities.findByActiveTrueOrderByName()).willReturn(List.of(addis));

		List<CityView> result = MarketScope.call(ETHIOPIA, () -> service.findActiveCities());

		assertThat(result.getFirst().names()).containsExactly(new LocalizedName("am", "አዲስ አበባ", true),
				new LocalizedName("en", "Addis Ababa", false));
	}

	@Test
	void subCitiesOfAnActiveCityOfTheMarketAreListed() {
		SubCityEntity bole = new SubCityEntity(ADDIS_ABABA, "Bole", true);
		bole.putName(new TranslatedName("am", "ቦሌ", true));
		SubCityEntity saved = spy(bole);
		UUID boleId = UUID.fromString("01a2a7ec-2203-7072-8f15-adc36221eb3e");
		given(saved.getId()).willReturn(boleId);
		given(cities.existsByIdAndActiveTrue(ADDIS_ABABA)).willReturn(true);
		given(subCities.findByCityIdAndActiveTrueOrderByName(ADDIS_ABABA)).willReturn(List.of(saved));

		List<SubCityView> result = MarketScope.call(ETHIOPIA, () -> service.findActiveSubCities(ADDIS_ABABA));

		assertThat(result).containsExactly(
				new SubCityView(boleId, ADDIS_ABABA, "Bole", List.of(new LocalizedName("am", "ቦሌ", true))));
	}

	@Test
	void subCitiesOfACityTheMarketDoesNotHaveAreNotFound() {
		UUID elsewhere = UUID.fromString("01a2a257-e903-72f8-b839-5895b816ef90");
		given(cities.existsByIdAndActiveTrue(elsewhere)).willReturn(false);

		assertThatThrownBy(() -> MarketScope.call(ETHIOPIA, () -> service.findActiveSubCities(elsewhere)))
			.isInstanceOf(CityNotFoundException.class);
		verify(subCities, never()).findByCityIdAndActiveTrueOrderByName(elsewhere);
	}

	@Test
	void theAddressSchemaKeepsTheFieldOrder() {
		given(addressFields.findAllByOrderBySortOrder()).willReturn(
				List.of(new AddressFieldEntity("location", AddressInputType.LOCATION, 1, true, null),
						new AddressFieldEntity("landmark", AddressInputType.TEXT, 2, true, 200)));

		AddressSchemaView schema = MarketScope.call(ETHIOPIA, () -> service.getAddressSchema());

		assertThat(schema.fields()).extracting(AddressFieldView::key).containsExactly("location", "landmark");
		assertThat(schema.field("landmark").orElseThrow().maxLength()).isEqualTo(200);
	}

	@Test
	void marketConfigurationWithoutACurrentMarketIsAProgrammingError() {
		assertThatThrownBy(() -> service.findActiveSubCities(ADDIS_ABABA)).isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(service::getAddressSchema).isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(service::findActiveIdTypes).isInstanceOf(MarketScopeRequiredException.class);
	}

	/** Published services never enter a market scope themselves; the caller must have set one. */
	@Test
	void citiesWithoutACurrentMarketAreAProgrammingErrorNotAnEmptyList() {
		assertThatThrownBy(service::findActiveCities).isInstanceOf(MarketScopeRequiredException.class);
		verify(cities, never()).findByActiveTrueOrderByName();
	}

	private static MarketEntity ethiopia() {
		CurrencyEntity birr = mock();
		given(birr.getCode()).willReturn("ETB");
		given(birr.getExponent()).willReturn(2);
		given(birr.getName()).willReturn("Ethiopian Birr");
		java.util.List<LanguageEntity> languages = new java.util.ArrayList<>();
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

	private static MarketEntity uganda() {
		CurrencyEntity shilling = mock();
		given(shilling.getCode()).willReturn("UGX");
		given(shilling.getExponent()).willReturn(0);
		given(shilling.getName()).willReturn("Ugandan Shilling");
		java.util.List<LanguageEntity> languages = new java.util.ArrayList<>();
		languages.add(language("en", "English", "Latn"));
		MarketEntity market = mock();
		given(market.getId()).willReturn(UGANDA);
		given(market.getCode()).willReturn("UG");
		given(market.getName()).willReturn("Uganda");
		given(market.getDefaultCurrency()).willReturn(shilling);
		given(market.getLanguages()).willReturn(languages);
		given(market.getTimeZone()).willReturn(ZoneId.of("Africa/Kampala"));
		given(market.isActive()).willReturn(false);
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
