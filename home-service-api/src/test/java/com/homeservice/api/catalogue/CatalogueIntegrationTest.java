package com.homeservice.api.catalogue;

import static com.homeservice.api.catalogue.CatalogueSeed.ARADA_ZONE;
import static com.homeservice.api.catalogue.CatalogueSeed.BOLE_ZONE;
import static com.homeservice.api.catalogue.CatalogueSeed.ETHIOPIA;
import static com.homeservice.api.catalogue.CatalogueSeed.HOUSE_CLEANING;
import static com.homeservice.api.catalogue.CatalogueSeed.HOUSE_CLEANING_CODE;
import static com.homeservice.api.catalogue.CatalogueSeed.KAMPALA;
import static com.homeservice.api.catalogue.CatalogueSeed.KIRKOS_ZONE;
import static com.homeservice.api.catalogue.CatalogueSeed.UGANDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.market.MarketScopeRequiredException;

/**
 * The seeded Ethiopia catalogue through the published API (Plan P0.21): risk tiers, the
 * illustrative cleaning service with its translations, variants, scope and zone availability,
 * scoped to its market; and the database keeping catalogue rows within one market.
 */
@IntegrationTest
class CatalogueIntegrationTest {

	static final UUID UGANDA_TEST_ZONE = UUID.fromString("01a2a96c-a780-7fff-8000-000000000001");

	@Autowired
	CatalogueService catalogue;

	@Autowired
	JdbcClient jdbc;

	@AfterEach
	void removeTestRows() {
		jdbc.sql("delete from service_zones where coverage_zone_id = ?").param(UGANDA_TEST_ZONE).update();
		jdbc.sql("delete from coverage_zones where id = ?").param(UGANDA_TEST_ZONE).update();
		jdbc.sql("update coverage_zones set active = true where id = ?").param(ARADA_ZONE).update();
	}

	@Test
	void ethiopiaHasTheTwoRiskTiersOfTheDesign() {
		List<RiskTierView> tiers = MarketScope.call(ETHIOPIA, catalogue::findRiskTiers);

		assertThat(tiers).extracting(RiskTierView::code).containsExactly("standard", "enhanced-safeguarding");
		assertThat(tiers.get(1).names()).containsExactly(new CatalogueName("am", "የተጠናከረ ጥበቃ", true),
				new CatalogueName("en", "Enhanced safeguarding", false));
	}

	@Test
	void theIllustrativeCleaningCategoryAndServiceAreListedInEnglishAndAmharic() {
		List<CategoryView> categories = MarketScope.call(ETHIOPIA, catalogue::findActiveCategories);
		List<ServiceSummaryView> services = MarketScope.call(ETHIOPIA, () -> catalogue.findActiveServices(null, null));

		assertThat(categories).singleElement().satisfies(category -> {
			assertThat(category.code()).isEqualTo("cleaning");
			assertThat(category.illustrative()).isTrue();
			assertThat(category.texts()).extracting(CatalogueText::language, CatalogueText::needsReview)
				.containsExactly(tuple("am", true),
						tuple("en", false));
		});
		assertThat(services).singleElement().satisfies(service -> {
			assertThat(service.code()).isEqualTo(HOUSE_CLEANING_CODE);
			assertThat(service.categoryCode()).isEqualTo("cleaning");
			assertThat(service.riskTierCode()).isEqualTo("standard");
			assertThat(service.models()).containsExactly(ServiceModel.ONE_TIME_VISIT, ServiceModel.RECURRING_PLAN);
			assertThat(service.illustrative()).isTrue();
			assertThat(service.texts()).extracting(CatalogueText::name).containsExactly("የቤት ጽዳት", "House cleaning");
		});
	}

	@Test
	void theServiceHasVariantsScopeAndZones() {
		ServiceView service = MarketScope.call(ETHIOPIA, () -> catalogue.getActiveService(HOUSE_CLEANING_CODE));

		assertThat(service.id()).isEqualTo(HOUSE_CLEANING);
		assertThat(service.riskTier().code()).isEqualTo("standard");
		assertThat(service.variants()).extracting(VariantView::code).containsExactly("regular", "deep");
		assertThat(service.variants().get(0).scope()).isEmpty();
		assertThat(service.variants().get(1).inclusions()).extracting(ScopeItemView::code)
			.containsExactly("inside-cupboards");
		assertThat(service.inclusions()).extracting(ScopeItemView::code)
			.containsExactly("dusting", "floors", "kitchen-and-bathrooms");
		assertThat(service.exclusions()).extracting(ScopeItemView::code).containsExactly("trades", "laundry-and-ironing");
		assertThat(service.exclusions().get(0).names()).contains(new CatalogueName("en",
				"Plumbing, electrical work and other trades", false));
		assertThat(service.zoneIds()).containsExactly(BOLE_ZONE, KIRKOS_ZONE, ARADA_ZONE);
	}

	@Test
	void servicesFilterByCategoryAndZone() {
		assertThat(MarketScope.call(ETHIOPIA, () -> catalogue.findActiveServices("cleaning", BOLE_ZONE)))
			.extracting(ServiceSummaryView::code).containsExactly(HOUSE_CLEANING_CODE);
		assertThat(MarketScope.call(ETHIOPIA, () -> catalogue.findActiveServices("childcare", null))).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> catalogue.findActiveServices(null, UUID.randomUUID()))).isEmpty();
	}

	@Test
	void aZoneMarketsClosedListsNoService() {
		jdbc.sql("update coverage_zones set active = false where id = ?").param(ARADA_ZONE).update();

		assertThat(MarketScope.call(ETHIOPIA, () -> catalogue.findActiveServices(null, ARADA_ZONE))).isEmpty();
		assertThat(MarketScope.call(ETHIOPIA, () -> catalogue.getActiveService(HOUSE_CLEANING_CODE)).zoneIds())
			.containsExactly(BOLE_ZONE, KIRKOS_ZONE);
		assertThat(MarketScope.call(ETHIOPIA, () -> catalogue.findActiveServices(null, BOLE_ZONE)))
			.extracting(ServiceSummaryView::code).containsExactly(HOUSE_CLEANING_CODE);
	}

	@Test
	void anotherMarketSeesNoneOfIt() {
		assertThat(MarketScope.call(UGANDA, catalogue::findActiveCategories)).isEmpty();
		assertThat(MarketScope.call(UGANDA, () -> catalogue.findActiveServices(null, null))).isEmpty();
		assertThat(MarketScope.call(UGANDA, catalogue::findRiskTiers)).isEmpty();
		assertThatThrownBy(() -> MarketScope.call(UGANDA, () -> catalogue.getActiveService(HOUSE_CLEANING_CODE)))
			.isInstanceOf(ServiceNotFoundException.class);
	}

	@Test
	void theCatalogueNeedsACurrentMarket() {
		assertThatThrownBy(catalogue::findActiveCategories).isInstanceOf(MarketScopeRequiredException.class);
		assertThatThrownBy(() -> catalogue.getActiveService(HOUSE_CLEANING_CODE))
			.isInstanceOf(MarketScopeRequiredException.class);
	}

	@Test
	void aServiceCannotBeMadeAvailableInAZoneOfAnotherMarket() {
		jdbc.sql("""
				insert into coverage_zones (id, market_id, city_id, name, boundary, illustrative, active, version,
				                            created_at, updated_at)
				values (?, ?, ?, 'Catalogue test zone', ST_Multi(ST_GeomFromText(
				    'POLYGON((32.50 0.30, 32.60 0.30, 32.60 0.40, 32.50 0.40, 32.50 0.30))', 4326)),
				    true, true, 0, now(), now())""")
			.param(UGANDA_TEST_ZONE)
			.param(UGANDA)
			.param(KAMPALA)
			.update();

		assertThatThrownBy(() -> jdbc.sql("""
				insert into service_zones (id, market_id, service_id, coverage_zone_id, version, created_at, updated_at)
				values (?, ?, ?, ?, 0, now(), now())""")
			.param(UUID.randomUUID())
			.param(ETHIOPIA)
			.param(HOUSE_CLEANING)
			.param(UGANDA_TEST_ZONE)
			.update()).hasMessageContaining("service_zones_coverage_zone_id_market_id_fkey");
	}

}
