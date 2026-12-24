package com.homeservice.api.markets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.id.UuidV7;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Ethiopia's seeded market configuration (Plan P0.13, Design §13.2), read through the published
 * services: Addis Ababa and its sub-cities, the address schema, ID types and public holidays.
 */
@IntegrationTest
class MarketsConfigurationIntegrationTest {

	static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	static final UUID ADDIS_ABABA = UUID.fromString("01a2a257-e902-720c-ae6b-21560f08ddbf");

	static final List<String> NAME_TABLES = List.of("city_names", "sub_city_names", "coverage_zone_names",
			"address_field_labels", "id_type_names", "public_holiday_names");

	@Autowired
	MarketService markets;

	@Autowired
	BusinessCalendarService calendars;

	@Autowired
	JdbcClient jdbc;

	@Test
	void addisAbabaHasItsElevenSubCitiesInEnglishAndAmharic() {
		List<SubCityView> subCities = MarketScope.call(ETHIOPIA, () -> markets.findActiveSubCities(ADDIS_ABABA));

		assertThat(subCities).extracting(SubCityView::name)
			.containsExactly("Addis Ketema", "Akaky Kaliti", "Arada", "Bole", "Gullele", "Kirkos", "Kolfe Keranio",
					"Lemi Kura", "Lideta", "Nifas Silk-Lafto", "Yeka");
		assertThat(subCities).allSatisfy(subCity -> {
			assertThat(subCity.cityId()).isEqualTo(ADDIS_ABABA);
			assertThat(subCity.names()).extracting(LocalizedName::languageCode).containsExactly("am", "en");
		});
		assertThat(subCities.get(3).names()).containsExactly(new LocalizedName("am", "ቦሌ", true),
				new LocalizedName("en", "Bole", false));
	}

	@Test
	void addisAbabaHasAnAmharicName() {
		List<CityView> cities = MarketScope.call(ETHIOPIA, () -> markets.findActiveCities());

		assertThat(cities).singleElement().satisfies(city -> assertThat(city.names())
			.containsExactly(new LocalizedName("am", "አዲስ አበባ", true), new LocalizedName("en", "Addis Ababa", false)));
	}

	@Test
	void anotherMarketsCityHasNoSubCitiesHere() {
		assertThatThrownBy(() -> MarketScope.call(UGANDA, () -> markets.findActiveSubCities(ADDIS_ABABA)))
			.isInstanceOf(CityNotFoundException.class);
	}

	/** Design §13.2: map pin first, city, sub-city, woreda, optional house number, landmark; never a postcode. */
	@Test
	void ethiopiasAddressSchemaFollowsTheDesign() {
		AddressSchemaView schema = MarketScope.call(ETHIOPIA, () -> markets.getAddressSchema());

		assertThat(schema.fields()).extracting(AddressFieldView::key)
			.containsExactly("location", "city", "sub_city", "woreda", "house_number", "landmark", "building", "floor",
					"apartment");
		assertThat(schema.fields()).filteredOn(AddressFieldView::required)
			.extracting(AddressFieldView::key)
			.containsExactly("location", "city", "sub_city", "woreda", "landmark");
		assertThat(schema.field("location").orElseThrow().inputType()).isEqualTo(AddressInputType.LOCATION);
		assertThat(schema.field("sub_city").orElseThrow().inputType()).isEqualTo(AddressInputType.SUB_CITY);
		assertThat(schema.field("landmark").orElseThrow().labels()).containsExactly(
				new LocalizedName("am", "መለያ ምልክት", true), new LocalizedName("en", "Landmark", false));
		assertThat(schema.field("postcode")).isEmpty();
		assertThat(schema.validate(Map.of("location", "8.995,38.8", "city", ADDIS_ABABA.toString(), "sub_city",
				"01a2a7ec-2203-7072-8f15-adc36221eb3e", "woreda", "Woreda 00 (example)", "landmark",
				"Behind the example building, blue gate"))).isEmpty();
	}

	/** A sub-city must belong to a city of its own market: the composite foreign key refuses the rest. */
	@Test
	void aSubCityCannotPointAtAnotherMarketsCity() {
		assertThatThrownBy(() -> jdbc.sql("insert into sub_cities (id, market_id, city_id, name, active, version,"
				+ " created_at, updated_at) values (?, ?, ?, 'Cross-market (test)', true, 0, now(), now())")
			.param(UUID.fromString("01a2a7ec-2300-7000-8000-000000000002"))
			.param(UGANDA)
			.param(ADDIS_ABABA)
			.update()).rootCause().hasMessageContaining("sub_cities_city_id_market_id_fkey");
	}

	/** The table rejects a mistyped holiday rule, as {@code PublicHolidayView} does. */
	@Test
	void aHolidayRuleForADayThatNeverExistsIsRejectedByTheDatabase() {
		for (String rule : List.of("'GREGORIAN_FIXED', 4, 31", "'GREGORIAN_FIXED', 2, 30", "'ETHIOPIAN_FIXED', 1, 31",
				"'ETHIOPIAN_FIXED', 13, 7")) {
			assertThatThrownBy(() -> jdbc.sql("insert into public_holidays (id, market_id, code, date_rule, rule_month,"
					+ " rule_day, active, version, created_at, updated_at) values ('01a2a7ec-2300-7000-8000-000000000003',"
					+ " '01a2a257-e900-707e-b680-b0b449442485', 'TYPO', " + rule + ", true, 0, now(), now())").update())
				.as(rule)
				.rootCause()
				.hasMessageContaining("check constraint");
		}
	}

	@Test
	void kampalaHasItsEnglishName() {
		assertThat(MarketScope.call(UGANDA, () -> markets.findActiveCities())).singleElement()
			.satisfies(city -> assertThat(city.names()).containsExactly(new LocalizedName("en", "Kampala", false)));
	}

	@Test
	void ethiopiaAcceptsTheIdTypesOfTheDesign() {
		assertThat(MarketScope.call(ETHIOPIA, () -> markets.findActiveIdTypes())).extracting(IdTypeView::code)
			.containsExactly("FAYDA", "KEBELE_ID", "PASSPORT", "DRIVING_LICENCE");
	}

	@Test
	void ugandaHasNoneOfThisConfigurationYet() {
		assertThat(MarketScope.call(UGANDA, () -> markets.getAddressSchema()).fields()).isEmpty();
		assertThat(MarketScope.call(UGANDA, () -> markets.findActiveIdTypes())).isEmpty();
		assertThat(MarketScope.call(UGANDA, () -> calendars.findPublicHolidays())).isEmpty();
	}

	/** Only holidays that never move have a rule; the rest wait for administrators to enter dates. */
	@Test
	void ethiopiasFixedPublicHolidaysIn2027() {
		SortedMap<LocalDate, List<PublicHolidayView>> holidays = MarketScope.call(ETHIOPIA, () -> calendars.publicHolidaysIn(2027));

		assertThat(holidays.keySet()).containsExactly(LocalDate.of(2027, 3, 2), LocalDate.of(2027, 5, 1),
				LocalDate.of(2027, 5, 5), LocalDate.of(2027, 5, 28), LocalDate.of(2027, 9, 12), LocalDate.of(2027, 9, 28));
		assertThat(holidays.get(LocalDate.of(2027, 9, 12))).extracting(PublicHolidayView::code).containsExactly("ENKUTATASH");
		assertThat(holidays.get(LocalDate.of(2027, 9, 28))).extracting(PublicHolidayView::code).containsExactly("MESKEL");
	}

	@Test
	void movingHolidaysAreDefinedButHaveNoGuessedDates() {
		List<PublicHolidayView> holidays = MarketScope.call(ETHIOPIA, () -> calendars.findPublicHolidays());

		assertThat(holidays).extracting(PublicHolidayView::code)
			.containsExactlyInAnyOrder("ENKUTATASH", "MESKEL", "GENNA", "TIMKET", "ADWA_VICTORY_DAY", "SIKLET", "FASIKA",
					"LABOUR_DAY", "PATRIOTS_VICTORY_DAY", "DERG_DOWNFALL_DAY", "EID_AL_FITR", "EID_AL_ADHA", "MAWLID");
		assertThat(holidays).filteredOn(holiday -> holiday.dateRule() == HolidayDateRule.ANNOUNCED)
			.extracting(PublicHolidayView::code)
			.containsExactlyInAnyOrder("GENNA", "TIMKET", "SIKLET", "FASIKA", "EID_AL_FITR", "EID_AL_ADHA", "MAWLID")
			.hasSize(7);
		assertThat(holidays).allSatisfy(holiday -> {
			assertThat(holiday.announcedDates()).isEmpty();
			assertThat(holiday.names()).extracting(LocalizedName::languageCode).containsExactly("am", "en");
		});
	}

	@Test
	void businessHoursAndZonesAreMarkedIllustrative() {
		assertThat(jdbc.sql("select count(*) from business_hours where not illustrative").query(Integer.class).single())
			.isZero();
		assertThat(jdbc.sql("select count(*) from coverage_zones where not illustrative").query(Integer.class).single())
			.isZero();
		assertThat(jdbc.sql("select count(*) from coverage_zones").query(Integer.class).single()).isEqualTo(3);
	}

	/** AGENTS.md section 7: AI-written Amharic is marked for review until a native speaker checks it. */
	@Test
	void everyAmharicTextIsMarkedForReview() {
		for (String table : NAME_TABLES) {
			assertThat(jdbc.sql("select count(*) from " + table + " where language_code = 'am' and not needs_review")
				.query(Integer.class)
				.single()).as(table).isZero();
			assertThat(jdbc.sql("select count(*) from " + table + " where language_code = 'am'")
				.query(Integer.class)
				.single()).as(table).isPositive();
		}
	}

	@Test
	void seededIdsAreUuidV7AndRowsAreEthiopias() {
		List<UUID> ids = jdbc.sql("""
				select id from sub_cities union all select id from coverage_zones union all select id from address_fields
				union all select id from id_types union all select id from public_holidays
				union all select id from business_hours""").query(UUID.class).list();
		List<UUID> marketIds = jdbc.sql("""
				select market_id from sub_cities union all select market_id from address_fields
				union all select market_id from id_types union all select market_id from public_holidays
				union all select market_id from business_hours""").query(UUID.class).list();

		assertThat(ids).hasSize(11 + 3 + 9 + 4 + 13 + 5).doesNotHaveDuplicates()
			.allSatisfy(id -> assertThat(UuidV7.isVersion7(id)).isTrue());
		assertThat(marketIds).containsOnly(ETHIOPIA);
	}

	@Test
	void businessHoursAreInTheMarketsTimeZone() {
		assertThat(MarketScope.call(ETHIOPIA, () -> calendars.calendar()).zone()).isEqualTo(ZoneId.of("Africa/Addis_Ababa"));
	}

}
