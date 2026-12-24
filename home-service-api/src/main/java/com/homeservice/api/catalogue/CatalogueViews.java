package com.homeservice.api.catalogue;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.homeservice.api.catalogue.persistence.CategoryEntity;
import com.homeservice.api.catalogue.persistence.RiskTierEntity;
import com.homeservice.api.catalogue.persistence.ScopeItemEntity;
import com.homeservice.api.catalogue.persistence.ServiceEntity;
import com.homeservice.api.catalogue.persistence.TranslatedName;
import com.homeservice.api.catalogue.persistence.TranslatedText;
import com.homeservice.api.catalogue.persistence.VariantEntity;

/** Maps catalogue entities to the published views, by hand. */
final class CatalogueViews {

	private CatalogueViews() {
	}

	static CategoryView of(CategoryEntity category) {
		return new CategoryView(category.getId(), category.getCode(), category.isIllustrative(), category.isActive(),
				texts(category.getTexts()));
	}

	static RiskTierView of(RiskTierEntity tier) {
		return new RiskTierView(tier.getId(), tier.getCode(), names(tier.getNames()));
	}

	static ScopeItemView of(ScopeItemEntity item) {
		return new ScopeItemView(item.getId(), item.getCode(), item.getKind(), names(item.getNames()));
	}

	static VariantView of(VariantEntity variant, List<ScopeItemEntity> serviceScope) {
		return new VariantView(variant.getId(), variant.getCode(), texts(variant.getTexts()),
				serviceScope.stream()
					.filter(item -> variant.getId().equals(item.getVariantId()))
					.map(CatalogueViews::of)
					.toList());
	}

	static ServiceSummaryView summary(ServiceEntity service, String categoryCode, String riskTierCode) {
		return new ServiceSummaryView(service.getId(), service.getCode(), categoryCode, riskTierCode,
				models(service.getModels()), service.isIllustrative(), texts(service.getTexts()));
	}

	static ServiceView of(ServiceEntity service, String categoryCode, RiskTierEntity riskTier,
			List<VariantEntity> variants, List<ScopeItemEntity> scope, List<UUID> zoneIds) {
		return new ServiceView(service.getId(), service.getCode(), categoryCode, of(riskTier),
				models(service.getModels()), service.isIllustrative(), service.isActive(), texts(service.getTexts()),
				variants.stream().filter(VariantEntity::isActive).map(variant -> of(variant, scope)).toList(),
				scope.stream().filter(item -> item.getVariantId() == null).map(CatalogueViews::of).toList(),
				zoneIds.stream().sorted().toList());
	}

	static List<ServiceModel> models(Set<ServiceModel> models) {
		return models.stream().sorted().toList();
	}

	static List<CatalogueText> texts(Set<TranslatedText> texts) {
		return texts.stream()
			.map(text -> new CatalogueText(text.getLanguageCode(), text.getName(), text.getDescription(),
					text.isNeedsReview()))
			.sorted(Comparator.comparing(CatalogueText::language))
			.toList();
	}

	static List<CatalogueName> names(Set<TranslatedName> names) {
		return names.stream()
			.map(name -> new CatalogueName(name.getLanguageCode(), name.getName(), name.isNeedsReview()))
			.sorted(Comparator.comparing(CatalogueName::language))
			.toList();
	}

}
