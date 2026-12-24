package com.homeservice.api.catalogue;

import static com.homeservice.api.catalogue.CatalogueSeed.BOLE_ZONE;
import static com.homeservice.api.catalogue.CatalogueSeed.ETHIOPIA;
import static com.homeservice.api.catalogue.CatalogueSeed.KIRKOS_ZONE;
import static com.homeservice.api.catalogue.CatalogueSeed.UGANDA;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.homeservice.api.IntegrationTest;
import com.homeservice.api.administration.AuditEntry;
import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Catalogue changes through the Java Admin API (Plan P0.21): categories, services, variants,
 * inclusions and exclusions, translations and zone availability, with their rules.
 */
@IntegrationTest
class CatalogueAdministrationIntegrationTest {

	static final List<CatalogueText> TEXTS = List.of(new CatalogueText("en", "Test entry", "Fake test data.", false),
			new CatalogueText("am", "የሙከራ ግቤት", "የሙከራ መረጃ።", true));

	static final Actor STAFF = Actor.staff("test-catalogue-editor");

	static final List<CatalogueName> NAMES = List.of(new CatalogueName("en", "Test item", false));

	@Autowired
	CatalogueAdministration administration;

	@Autowired
	CatalogueService catalogue;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	AuditLog auditLog;

	private final String suffix = Long.toString(System.nanoTime(), 36);

	@AfterEach
	void removeTestRows() {
		jdbc.sql("delete from services where code like 'test-admin-%'").update();
		jdbc.sql("delete from service_categories where code like 'test-admin-%'").update();
	}

	@Test
	void createsAServiceWithVariantsScopeAndZones() {
		ServiceView created = inEthiopia(() -> {
			administration.createCategory(new NewCategory(code("category"), 9, true, TEXTS));
			administration.createService(new NewService(code("service"), code("category"), "enhanced-safeguarding",
					Set.of(ServiceModel.PLACEMENT, ServiceModel.ONE_TIME_VISIT), 1, true, TEXTS), STAFF);
			administration.addVariant(code("service"), new NewVariant("part-time", 2, TEXTS));
			administration.addVariant(code("service"), new NewVariant("full-time", 1, TEXTS));
			administration.addScopeItem(code("service"),
					new NewScopeItem(ScopeItemKind.EXCLUDED, "medical-care", null, 1, NAMES));
			administration.addScopeItem(code("service"),
					new NewScopeItem(ScopeItemKind.INCLUDED, "meals", "full-time", 1, NAMES));
			return administration.setAvailableZones(code("service"), Set.of(BOLE_ZONE));
		});

		assertThat(created.riskTier().code()).isEqualTo("enhanced-safeguarding");
		assertThat(created.models()).containsExactly(ServiceModel.ONE_TIME_VISIT, ServiceModel.PLACEMENT);
		assertThat(created.texts()).extracting(CatalogueText::language).containsExactly("am", "en");
		assertThat(created.variants()).extracting(VariantView::code).containsExactly("full-time", "part-time");
		assertThat(created.variants().get(0).inclusions()).extracting(ScopeItemView::code).containsExactly("meals");
		assertThat(created.exclusions()).extracting(ScopeItemView::code).containsExactly("medical-care");
		assertThat(created.zoneIds()).containsExactly(BOLE_ZONE);
		assertThat(inEthiopia(() -> catalogue.findActiveServices(code("category"), BOLE_ZONE)))
			.extracting(ServiceSummaryView::code).containsExactly(code("service"));
		assertThat(inEthiopia(() -> catalogue.findActiveServices(code("category"), KIRKOS_ZONE))).isEmpty();
	}

	@Test
	void availabilityIsReplacedByTheGivenZones() {
		createService();

		assertThat(inEthiopia(() -> administration.setAvailableZones(code("service"), Set.of(BOLE_ZONE, KIRKOS_ZONE)))
			.zoneIds()).containsExactlyInAnyOrder(BOLE_ZONE, KIRKOS_ZONE);
		assertThat(inEthiopia(() -> administration.setAvailableZones(code("service"), Set.of(KIRKOS_ZONE))).zoneIds())
			.containsExactly(KIRKOS_ZONE);
		assertThat(inEthiopia(() -> administration.setAvailableZones(code("service"), Set.of())).zoneIds()).isEmpty();
	}

	@Test
	void onlyActiveZonesOfTheMarketCanBeChosen() {
		createService();

		assertThatThrownBy(() -> inEthiopia(() -> administration.setAvailableZones(code("service"),
				Set.of(UUID.fromString("01a2a96c-a780-7fff-8000-0000000000ff")))))
			.isInstanceOf(InvalidCatalogueEntryException.class);
		assertThat(inEthiopia(() -> administration.getService(code("service"))).zoneIds()).isEmpty();
	}

	@Test
	void deactivatingAServiceOrItsCategoryHidesItFromCustomers() {
		createService();

		inEthiopia(() -> administration.deactivateService(code("service")));
		assertThatThrownBy(() -> inEthiopia(() -> catalogue.getActiveService(code("service"))))
			.isInstanceOf(ServiceNotFoundException.class);
		assertThat(inEthiopia(() -> administration.getService(code("service"))).active()).isFalse();

		inEthiopia(() -> administration.activateService(code("service")));
		inEthiopia(() -> administration.deactivateCategory(code("category")));
		assertThatThrownBy(() -> inEthiopia(() -> catalogue.getActiveService(code("service"))))
			.isInstanceOf(ServiceNotFoundException.class);
		assertThat(inEthiopia(() -> catalogue.findActiveServices(code("category"), null))).isEmpty();
		assertThat(inEthiopia(catalogue::findActiveCategories)).extracting(CategoryView::code)
			.doesNotContain(code("category"));
	}

	@Test
	void entriesBreakingTheRulesAreRefused() {
		createService();

		assertThatThrownBy(() -> inEthiopia(() -> administration
			.createCategory(new NewCategory("Not_A_Code", 1, true, TEXTS))))
			.isInstanceOf(InvalidCatalogueEntryException.class);
		assertThatThrownBy(() -> inEthiopia(() -> administration.createCategory(new NewCategory(code("other"), 1, true,
				List.of(new CatalogueText("am", "ጽዳት", "", true))))))
			.isInstanceOf(InvalidCatalogueEntryException.class)
			.hasMessageContaining("English");
		assertThatThrownBy(() -> inEthiopia(() -> administration.createService(new NewService(code("other"),
				code("category"), "standard", Set.of(), 1, true, TEXTS), STAFF)))
			.isInstanceOf(InvalidCatalogueEntryException.class);
		assertThatThrownBy(() -> inEthiopia(() -> administration.createService(new NewService(code("other"),
				"test-no-such-category", "standard", Set.of(ServiceModel.ONE_TIME_VISIT), 1, true, TEXTS), STAFF)))
			.isInstanceOf(InvalidCatalogueEntryException.class);
		assertThatThrownBy(() -> inEthiopia(() -> administration.createService(new NewService(code("other"),
				code("category"), "no-such-tier", Set.of(ServiceModel.ONE_TIME_VISIT), 1, true, TEXTS), STAFF)))
			.isInstanceOf(InvalidCatalogueEntryException.class);
		assertThatThrownBy(() -> inEthiopia(() -> administration.createService(new NewService(code("service"),
				code("category"), "standard", Set.of(ServiceModel.ONE_TIME_VISIT), 1, true, TEXTS), STAFF)))
			.isInstanceOf(InvalidCatalogueEntryException.class)
			.hasMessageContaining("already exists");
		assertThatThrownBy(() -> inEthiopia(() -> administration.addScopeItem(code("service"),
				new NewScopeItem(ScopeItemKind.INCLUDED, "meals", "no-such-variant", 1, NAMES))))
			.isInstanceOf(InvalidCatalogueEntryException.class);
	}

	@Test
	void creatingAServiceIsAuditedWithItsRiskTier() {
		inEthiopia(() -> administration.createCategory(new NewCategory(code("category"), 9, true, TEXTS)));
		ServiceView created = inEthiopia(() -> administration.createService(new NewService(code("service"),
				code("category"), "enhanced-safeguarding", Set.of(ServiceModel.PLACEMENT), 1, true, TEXTS), STAFF));

		List<AuditEntry> entries = inEthiopia(
				() -> auditLog.entriesFor(ETHIOPIA, "catalogue.service", created.id().toString()));
		assertThat(entries).singleElement().satisfies(entry -> {
			assertThat(entry.action()).isEqualTo("catalogue.service.created");
			assertThat(entry.actor()).isEqualTo(STAFF);
			assertThat(entry.marketId()).isEqualTo(ETHIOPIA);
			assertThat(entry.details()).contains("\"riskTier\":\"enhanced-safeguarding\"")
				.contains("\"code\":\"" + code("service") + "\"");
		});
	}

	@Test
	void textsMustBeInALanguageOfTheMarket() {
		assertThatThrownBy(() -> inEthiopia(() -> administration.createCategory(new NewCategory(code("category"), 9,
				true, List.of(new CatalogueText("en-US", "Test", "Fake test data.", false),
						new CatalogueText("en", "Test", "Fake test data.", false))))))
			.isInstanceOf(InvalidCatalogueEntryException.class)
			.hasMessageContaining("en-US");
		assertThatThrownBy(() -> inEthiopia(() -> administration.createCategory(new NewCategory(code("category"), 9,
				true, List.of(new CatalogueText("en", "Test", "Fake test data.", false),
						new CatalogueText("lg", "Test", "Fake test data.", false))))))
			.isInstanceOf(InvalidCatalogueEntryException.class)
			.hasMessageContaining("Not a language of the market: lg");
	}

	@Test
	void textsOfAMarketBeingSetUpMustBeInItsLanguagesToo() {
		// Uganda is configured but not active, and offers only English (markets seed).
		assertThatThrownBy(() -> inUganda(() -> administration.createCategory(new NewCategory(code("category"), 9,
				true, List.of(new CatalogueText("en", "Test", "Fake test data.", false),
						new CatalogueText("am", "የሙከራ", "የሙከራ መረጃ።", true))))))
			.isInstanceOf(InvalidCatalogueEntryException.class)
			.hasMessageContaining("Not a language of the market: am");
		assertThatThrownBy(() -> inUganda(() -> administration.createCategory(new NewCategory(code("category"), 9,
				true, List.of(new CatalogueText("en", "Test", "Fake test data.", false),
						new CatalogueText("fr", "Test", "Fake test data.", false))))))
			.isInstanceOf(InvalidCatalogueEntryException.class)
			.hasMessageContaining("Not a language of the market: fr");
		assertThat(inUganda(() -> administration.createCategory(new NewCategory(code("category"), 9, true,
				List.of(new CatalogueText("en", "Test", "Fake test data.", false))))).code())
			.isEqualTo(code("category"));
	}

	@Test
	void theDatabaseKeepsAVariantsScopeItemOnItsOwnService() {
		createService();
		UUID serviceId = inEthiopia(() -> administration.getService(code("service"))).id();
		UUID variantOfAnotherService = UUID.fromString("01a2a96c-a780-7006-92fc-f09cf6f4df2b");

		assertThatThrownBy(() -> jdbc.sql("""
				insert into service_scope_items (id, market_id, service_id, variant_id, kind, code, sort_order, version,
				                                 created_at, updated_at)
				values (?, ?, ?, ?, 'INCLUDED', 'orphan', 1, 0, now(), now())""")
			.param(UUID.randomUUID())
			.param(ETHIOPIA)
			.param(serviceId)
			.param(variantOfAnotherService)
			.update()).hasMessageContaining("service_scope_items_variant_id_service_id_fkey");
	}

	private void createService() {
		inEthiopia(() -> {
			administration.createCategory(new NewCategory(code("category"), 9, true, TEXTS));
			return administration.createService(new NewService(code("service"), code("category"), "standard",
					Set.of(ServiceModel.ONE_TIME_VISIT), 1, true, TEXTS), STAFF);
		});
	}

	private String code(String what) {
		return "test-admin-" + what + "-" + suffix;
	}

	private static <T> T inEthiopia(Supplier<T> operation) {
		return MarketScope.call(ETHIOPIA, operation);
	}

	private static <T> T inUganda(Supplier<T> operation) {
		return MarketScope.call(UGANDA, operation);
	}

}
