package com.homeservice.api.catalogue;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.administration.AuditLog;
import com.homeservice.api.administration.AuditRecord;
import com.homeservice.api.catalogue.persistence.CategoryEntity;
import com.homeservice.api.catalogue.persistence.CategoryRepository;
import com.homeservice.api.catalogue.persistence.RiskTierEntity;
import com.homeservice.api.catalogue.persistence.RiskTierRepository;
import com.homeservice.api.catalogue.persistence.ScopeItemEntity;
import com.homeservice.api.catalogue.persistence.ScopeItemRepository;
import com.homeservice.api.catalogue.persistence.ServiceEntity;
import com.homeservice.api.catalogue.persistence.ServiceRepository;
import com.homeservice.api.catalogue.persistence.ServiceZoneEntity;
import com.homeservice.api.catalogue.persistence.ServiceZoneRepository;
import com.homeservice.api.catalogue.persistence.TranslatedName;
import com.homeservice.api.catalogue.persistence.TranslatedText;
import com.homeservice.api.catalogue.persistence.VariantEntity;
import com.homeservice.api.catalogue.persistence.VariantRepository;
import com.homeservice.api.markets.CoverageService;
import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.markets.LanguageView;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * Published API: changes to the current market's catalogue (Design §3, §5.1), for Admin. There
 * are no HTTP endpoints for it yet: they need staff sign-in and permissions (P0.12). Works in the
 * caller's {@link MarketScope}. Rule violations throw {@link InvalidCatalogueEntryException}.
 * <p>
 * Codes never change, because forms (and, later, prices) are keyed by them; what customers read
 * is the translated text. Every text list needs English; other languages are optional here, and
 * AI-written ones are marked {@code needsReview}. A text's language is a language code of the
 * platform ({@code en}, {@code am}, no region subtag) and one of the market's languages, also
 * while the market is being set up (inactive).
 * <p>
 * Creating a service, which assigns its risk tier, is appended to the audit log (Design §15.5):
 * the tier decides the provider vetting and safeguarding the service needs (Design §3.2, §12.4).
 * A future change of a service's tier must be audited the same way.
 * OPEN-QUESTION (P0.21, https://github.com/zekariass/home-service/pull/29, "risk tier assignment"):
 * whether childcare and elderly-assistance services must be on the enhanced-safeguarding tier by
 * rule, and who may assign or change a tier (for example with the safeguarding officer's
 * approval, Design §9.2), is not settled. Any tier of the market is accepted for now.
 */
@Service
@Transactional
public class CatalogueAdministration {

	static final Pattern CODE = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

	static final int MAX_CODE_LENGTH = 60;

	/** The platform's language codes ({@code languages.code}) have no region or script subtag. */
	private static final Pattern LANGUAGE_CODE = Pattern.compile("[a-z]{2,3}");

	private final CatalogueService catalogue;

	private final CategoryRepository categories;

	private final ServiceRepository services;

	private final RiskTierRepository riskTiers;

	private final VariantRepository variants;

	private final ScopeItemRepository scopeItems;

	private final ServiceZoneRepository serviceZones;

	private final CoverageService coverage;

	private final MarketService markets;

	private final AuditLog auditLog;

	CatalogueAdministration(CatalogueService catalogue, CategoryRepository categories, ServiceRepository services,
			RiskTierRepository riskTiers, VariantRepository variants, ScopeItemRepository scopeItems,
			ServiceZoneRepository serviceZones, CoverageService coverage, MarketService markets, AuditLog auditLog) {
		this.catalogue = catalogue;
		this.categories = categories;
		this.services = services;
		this.riskTiers = riskTiers;
		this.variants = variants;
		this.scopeItems = scopeItems;
		this.serviceZones = serviceZones;
		this.coverage = coverage;
		this.markets = markets;
		this.auditLog = auditLog;
	}

	public CategoryView createCategory(NewCategory category) {
		MarketScope.require();
		checkCode(category.code(), "category");
		checkSortOrder(category.sortOrder());
		if (categories.existsByCode(category.code())) {
			throw new InvalidCatalogueEntryException("A category with code " + category.code() + " already exists");
		}
		return CatalogueViews.of(categories.save(new CategoryEntity(category.code(), category.sortOrder(),
				category.illustrative(), texts(category.texts()))));
	}

	/**
	 * Creates an active service, available in no zone until {@link #setAvailableZones} is called,
	 * and appends {@code catalogue.service.created} with its risk tier to the audit log.
	 * @param actor the staff member (or, for seed data, the system) creating it
	 */
	public ServiceView createService(NewService service, Actor actor) {
		UUID marketId = MarketScope.require();
		checkCode(service.code(), "service");
		checkSortOrder(service.sortOrder());
		if (service.models().isEmpty()) {
			throw new InvalidCatalogueEntryException("A service allows at least one model");
		}
		if (services.existsByCode(service.code())) {
			throw new InvalidCatalogueEntryException("A service with code " + service.code() + " already exists");
		}
		CategoryEntity category = categories.findByCode(service.categoryCode())
			.orElseThrow(() -> new InvalidCatalogueEntryException("No category with code " + service.categoryCode()));
		RiskTierEntity tier = riskTiers.findByCode(service.riskTierCode())
			.orElseThrow(() -> new InvalidCatalogueEntryException("No risk tier with code " + service.riskTierCode()));
		ServiceEntity created = services.saveAndFlush(new ServiceEntity(category.getId(), tier.getId(), service.code(),
				service.sortOrder(), service.illustrative(), service.models(), texts(service.texts())));
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("code", service.code());
		details.put("category", category.getCode());
		details.put("riskTier", tier.getCode());
		details.put("models", service.models().stream().map(Enum::name).sorted().toList());
		details.put("illustrative", service.illustrative());
		auditLog.append(new AuditRecord(actor, "catalogue.service.created", "catalogue.service",
				created.getId().toString(), marketId, details));
		return getService(service.code());
	}

	public VariantView addVariant(String serviceCode, NewVariant variant) {
		MarketScope.require();
		ServiceEntity service = service(serviceCode);
		checkCode(variant.code(), "variant");
		checkSortOrder(variant.sortOrder());
		if (variants.existsByServiceIdAndCode(service.getId(), variant.code())) {
			throw new InvalidCatalogueEntryException("The service already has a variant " + variant.code());
		}
		return CatalogueViews.of(variants.save(new VariantEntity(service.getId(), variant.code(), variant.sortOrder(),
				texts(variant.texts()))), List.of());
	}

	public ScopeItemView addScopeItem(String serviceCode, NewScopeItem item) {
		MarketScope.require();
		ServiceEntity service = service(serviceCode);
		checkCode(item.code(), "scope item");
		checkSortOrder(item.sortOrder());
		UUID variantId = null;
		if (item.variantCode() != null) {
			variantId = variants.findByServiceIdOrderBySortOrderAscCodeAsc(service.getId()).stream()
				.filter(variant -> variant.getCode().equals(item.variantCode()))
				.findFirst()
				.map(VariantEntity::getId)
				.orElseThrow(() -> new InvalidCatalogueEntryException("The service has no variant " + item.variantCode()));
		}
		UUID scopeVariant = variantId;
		boolean repeated = scopeItems.findByServiceIdOrderBySortOrderAscCodeAsc(service.getId()).stream()
			.anyMatch(existing -> existing.getCode().equals(item.code())
					&& java.util.Objects.equals(existing.getVariantId(), scopeVariant));
		if (repeated) {
			throw new InvalidCatalogueEntryException("The service already has a scope item " + item.code());
		}
		return CatalogueViews.of(scopeItems.save(new ScopeItemEntity(service.getId(), variantId, item.kind(),
				item.code(), item.sortOrder(), names(item.names()))));
	}

	/**
	 * Makes the service available in exactly these coverage zones of the market, and nowhere
	 * else. Every zone must be an active zone of the current market.
	 */
	public ServiceView setAvailableZones(String serviceCode, Set<UUID> zoneIds) {
		MarketScope.require();
		ServiceEntity service = service(serviceCode);
		Set<UUID> activeZones = coverage.findActiveZones().stream().map(CoverageZoneView::id)
			.collect(Collectors.toSet());
		Set<UUID> unknown = new LinkedHashSet<>(zoneIds);
		unknown.removeAll(activeZones);
		if (!unknown.isEmpty()) {
			throw new InvalidCatalogueEntryException("Not active coverage zones of the market: " + unknown);
		}
		List<ServiceZoneEntity> existing = serviceZones.findByServiceIdOrderByCoverageZoneId(service.getId());
		Set<UUID> kept = new HashSet<>();
		for (ServiceZoneEntity zone : existing) {
			if (zoneIds.contains(zone.getCoverageZoneId())) {
				kept.add(zone.getCoverageZoneId());
			}
			else {
				serviceZones.delete(zone);
			}
		}
		zoneIds.stream().filter(zoneId -> !kept.contains(zoneId)).sorted()
			.forEach(zoneId -> serviceZones.save(new ServiceZoneEntity(service.getId(), zoneId)));
		serviceZones.flush();
		return getService(serviceCode);
	}

	public ServiceView activateService(String serviceCode) {
		service(serviceCode).activate();
		return getService(serviceCode);
	}

	/** Hides the service from customers. Its forms and their versions stay readable. */
	public ServiceView deactivateService(String serviceCode) {
		service(serviceCode).deactivate();
		return getService(serviceCode);
	}

	public CategoryView activateCategory(String categoryCode) {
		CategoryEntity category = category(categoryCode);
		category.activate();
		return CatalogueViews.of(category);
	}

	/** Hides the category, and with it every service in it, from customers. */
	public CategoryView deactivateCategory(String categoryCode) {
		CategoryEntity category = category(categoryCode);
		category.deactivate();
		return CatalogueViews.of(category);
	}

	/**
	 * A service, active or not, with its active variants, scope and zones.
	 * @throws ServiceNotFoundException if the market has no service with this code
	 */
	@Transactional(readOnly = true)
	public ServiceView getService(String serviceCode) {
		MarketScope.require();
		ServiceView view = catalogue.findService(serviceCode);
		if (view == null) {
			throw new ServiceNotFoundException(serviceCode);
		}
		return view;
	}

	private ServiceEntity service(String code) {
		MarketScope.require();
		return services.findByCode(code).orElseThrow(() -> new ServiceNotFoundException(code));
	}

	private CategoryEntity category(String code) {
		MarketScope.require();
		return categories.findByCode(code)
			.orElseThrow(() -> new InvalidCatalogueEntryException("No category with code " + code));
	}

	static void checkCode(@Nullable String code, String what) {
		if (code == null || code.length() > MAX_CODE_LENGTH || !CODE.matcher(code).matches()) {
			throw new InvalidCatalogueEntryException("A " + what + " code is lower-case letters and digits in words "
					+ "joined by hyphens, at most " + MAX_CODE_LENGTH + " characters: " + code);
		}
	}

	private static void checkSortOrder(int sortOrder) {
		if (sortOrder < 1) {
			throw new InvalidCatalogueEntryException("The sort order starts at 1: " + sortOrder);
		}
	}

	private Set<TranslatedText> texts(List<CatalogueText> texts) {
		checkLanguages(texts.stream().map(CatalogueText::language).toList());
		Set<TranslatedText> result = new LinkedHashSet<>();
		for (CatalogueText text : texts) {
			checkName(text.name());
			result.add(new TranslatedText(text.language(), text.name().strip(), text.description().strip(),
					text.needsReview()));
		}
		return result;
	}

	private Set<TranslatedName> names(List<CatalogueName> names) {
		checkLanguages(names.stream().map(CatalogueName::language).toList());
		Set<TranslatedName> result = new LinkedHashSet<>();
		for (CatalogueName name : names) {
			checkName(name.name());
			result.add(new TranslatedName(name.language(), name.name().strip(), name.needsReview()));
		}
		return result;
	}

	private void checkLanguages(List<String> languages) {
		if (!languages.contains("en")) {
			throw new InvalidCatalogueEntryException("English text is required");
		}
		if (new HashSet<>(languages).size() != languages.size()) {
			throw new InvalidCatalogueEntryException("One text per language");
		}
		languages.stream().filter(language -> !LANGUAGE_CODE.matcher(language).matches()).findFirst()
			.ifPresent(language -> {
				throw new InvalidCatalogueEntryException("Not a language code (two or three lower-case letters, no "
						+ "region): " + language);
			});
		// Whether the market is active or still being set up: a launch catalogue is written before
		// the market goes live, and its texts must already be in the market's languages.
		Set<String> offered = markets.currentMarket().languages().stream().map(LanguageView::code)
			.collect(Collectors.toSet());
		languages.stream().filter(language -> !offered.contains(language)).findFirst().ifPresent(language -> {
			throw new InvalidCatalogueEntryException("Not a language of the market: " + language);
		});
	}

	private static void checkName(String name) {
		if (name.isBlank()) {
			throw new InvalidCatalogueEntryException("A name must not be blank");
		}
	}

}
