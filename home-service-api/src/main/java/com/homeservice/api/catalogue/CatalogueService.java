package com.homeservice.api.catalogue;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.catalogue.persistence.CategoryEntity;
import com.homeservice.api.catalogue.persistence.CategoryRepository;
import com.homeservice.api.catalogue.persistence.RiskTierEntity;
import com.homeservice.api.catalogue.persistence.RiskTierRepository;
import com.homeservice.api.catalogue.persistence.ScopeItemRepository;
import com.homeservice.api.catalogue.persistence.ServiceEntity;
import com.homeservice.api.catalogue.persistence.ServiceRepository;
import com.homeservice.api.catalogue.persistence.ServiceZoneEntity;
import com.homeservice.api.catalogue.persistence.ServiceZoneRepository;
import com.homeservice.api.catalogue.persistence.VariantRepository;
import com.homeservice.api.markets.CoverageService;
import com.homeservice.api.markets.CoverageZoneView;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Published API: the current market's catalogue as customers see it (Design §3, §5.1): active
 * categories, active services in active categories with their variants, inclusions, exclusions,
 * risk tier and zone availability. Availability only counts coverage zones that markets still has
 * active ({@link CoverageService#findActiveZones()}): a zone operations closed lists no service,
 * though its service_zones rows stay, and count again if it is reopened. Works in the caller's {@link MarketScope} and throws
 * {@link com.homeservice.api.shared.market.MarketScopeRequiredException} without one. The forms
 * of services are in {@link ServiceForms}; changes go through {@link CatalogueAdministration}.
 */
@Service
@Transactional(readOnly = true)
public class CatalogueService {

	private final CategoryRepository categories;

	private final ServiceRepository services;

	private final RiskTierRepository riskTiers;

	private final VariantRepository variants;

	private final ScopeItemRepository scopeItems;

	private final ServiceZoneRepository serviceZones;

	private final CoverageService coverage;

	CatalogueService(CategoryRepository categories, ServiceRepository services, RiskTierRepository riskTiers,
			VariantRepository variants, ScopeItemRepository scopeItems, ServiceZoneRepository serviceZones,
			CoverageService coverage) {
		this.categories = categories;
		this.services = services;
		this.riskTiers = riskTiers;
		this.variants = variants;
		this.scopeItems = scopeItems;
		this.serviceZones = serviceZones;
		this.coverage = coverage;
	}

	/** The active categories, in display order. */
	public List<CategoryView> findActiveCategories() {
		MarketScope.require();
		return categories.findByActiveTrueOrderBySortOrderAscCodeAsc().stream().map(CatalogueViews::of).toList();
	}

	/**
	 * The active services of active categories, in display order (category, then service),
	 * optionally only those of one category or available in one coverage zone. An unknown category
	 * or zone, or a zone that is not active, gives an empty list.
	 */
	public List<ServiceSummaryView> findActiveServices(@Nullable String categoryCode, @Nullable UUID zoneId) {
		MarketScope.require();
		List<ServiceEntity> found = services.findActiveInActiveCategories();
		Map<UUID, String> categoryCodes = categories.findByIdIn(found.stream().map(ServiceEntity::getCategoryId)
			.distinct()
			.toList()).stream().collect(Collectors.toMap(CategoryEntity::getId, CategoryEntity::getCode));
		Map<UUID, String> tierCodes = riskTiers.findAll().stream()
			.collect(Collectors.toMap(RiskTierEntity::getId, RiskTierEntity::getCode));
		Set<UUID> inZone = (zoneId == null) ? null
				: !activeZoneIds().contains(zoneId) ? Set.of()
						: serviceZones.findByCoverageZoneId(zoneId).stream().map(ServiceZoneEntity::getServiceId)
							.collect(Collectors.toSet());
		return found.stream()
			.filter(service -> categoryCode == null || categoryCode.equals(categoryCodes.get(service.getCategoryId())))
			.filter(service -> inZone == null || inZone.contains(service.getId()))
			.map(service -> CatalogueViews.summary(service,
					Objects.requireNonNull(categoryCodes.get(service.getCategoryId())),
					Objects.requireNonNull(tierCodes.get(service.getRiskTierId()))))
			.toList();
	}

	/**
	 * An active service of an active category, with its active variants, scope and zones.
	 * @throws ServiceNotFoundException if there is none with this code
	 */
	public ServiceView getActiveService(String code) {
		MarketScope.require();
		ServiceView service = findService(code);
		if (service == null || !service.active() || !categoryActive(service)) {
			throw new ServiceNotFoundException(code);
		}
		return service;
	}

	/** The risk tiers, in display order. */
	public List<RiskTierView> findRiskTiers() {
		MarketScope.require();
		return riskTiers.findAllByOrderBySortOrderAscCodeAsc().stream().map(CatalogueViews::of).toList();
	}

	/** The service with this code, active or not, or {@code null}. For the module's own services. */
	@Nullable ServiceView findService(String code) {
		return services.findByCode(code).map(this::view).orElse(null);
	}

	private boolean categoryActive(ServiceView service) {
		return categories.findByCode(service.categoryCode()).map(CategoryEntity::isActive).orElse(false);
	}

	private Set<UUID> activeZoneIds() {
		return coverage.findActiveZones().stream().map(CoverageZoneView::id).collect(Collectors.toSet());
	}

	private ServiceView view(ServiceEntity service) {
		Set<UUID> activeZones = activeZoneIds();
		CategoryEntity category = categories.findById(service.getCategoryId()).orElseThrow();
		RiskTierEntity tier = riskTiers.findByIdIn(List.of(service.getRiskTierId())).stream().findFirst().orElseThrow();
		return CatalogueViews.of(service, category.getCode(), tier,
				variants.findByServiceIdOrderBySortOrderAscCodeAsc(service.getId()),
				scopeItems.findByServiceIdOrderBySortOrderAscCodeAsc(service.getId()),
				serviceZones.findByServiceIdOrderByCoverageZoneId(service.getId()).stream()
					.map(ServiceZoneEntity::getCoverageZoneId)
					.filter(activeZones::contains)
					.toList());
	}

}
