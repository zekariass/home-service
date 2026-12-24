package com.homeservice.api.catalogue.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.homeservice.api.catalogue.CatalogueName;
import com.homeservice.api.catalogue.CatalogueText;
import com.homeservice.api.catalogue.CategoryView;
import com.homeservice.api.catalogue.RiskTierView;
import com.homeservice.api.catalogue.ScopeItemView;
import com.homeservice.api.catalogue.ServiceFormView;
import com.homeservice.api.catalogue.ServiceModel;
import com.homeservice.api.catalogue.ServiceSummaryView;
import com.homeservice.api.catalogue.ServiceView;
import com.homeservice.api.catalogue.VariantView;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** The response records of {@code catalogue.yaml}, each mapping a published view by hand. */
final class CatalogueResponses {

	private CatalogueResponses() {
	}

	/** Contract schema {@code CatalogueText}. */
	record TextResponse(String language, String name, String description) {

		static List<TextResponse> from(List<CatalogueText> texts) {
			return texts.stream().map(text -> new TextResponse(text.language(), text.name(), text.description())).toList();
		}

	}

	/** Contract schema {@code CatalogueName}. */
	record NameResponse(String language, String name) {

		static List<NameResponse> from(List<CatalogueName> names) {
			return names.stream().map(name -> new NameResponse(name.language(), name.name())).toList();
		}

	}

	/** Contract schema {@code Category}. */
	record CategoryResponse(String code, boolean illustrative, List<TextResponse> texts) {

		static CategoryResponse from(CategoryView category) {
			return new CategoryResponse(category.code(), category.illustrative(), TextResponse.from(category.texts()));
		}

	}

	/** Contract schema {@code CategoryList}. */
	record CategoryListResponse(List<CategoryResponse> items) {

		static CategoryListResponse from(List<CategoryView> categories) {
			return new CategoryListResponse(categories.stream().map(CategoryResponse::from).toList());
		}

	}

	/** Contract schema {@code ServiceSummary}. */
	record ServiceSummaryResponse(String code, String categoryCode, String riskTier, List<ServiceModel> models,
			boolean illustrative, List<TextResponse> texts) {

		static ServiceSummaryResponse from(ServiceSummaryView service) {
			return new ServiceSummaryResponse(service.code(), service.categoryCode(), service.riskTierCode(),
					service.models(), service.illustrative(), TextResponse.from(service.texts()));
		}

	}

	/** Contract schema {@code ServiceSummaryList}. */
	record ServiceSummaryListResponse(List<ServiceSummaryResponse> items) {

		static ServiceSummaryListResponse from(List<ServiceSummaryView> services) {
			return new ServiceSummaryListResponse(services.stream().map(ServiceSummaryResponse::from).toList());
		}

	}

	/** Contract schema {@code RiskTier}. */
	record RiskTierResponse(String code, List<NameResponse> names) {

		static RiskTierResponse from(RiskTierView tier) {
			return new RiskTierResponse(tier.code(), NameResponse.from(tier.names()));
		}

	}

	/** Contract schema {@code ScopeItem}. */
	record ScopeItemResponse(String code, List<NameResponse> names) {

		static List<ScopeItemResponse> from(List<ScopeItemView> items) {
			return items.stream().map(item -> new ScopeItemResponse(item.code(), NameResponse.from(item.names()))).toList();
		}

	}

	/** Contract schema {@code Variant}. */
	record VariantResponse(String code, List<TextResponse> texts, List<ScopeItemResponse> inclusions,
			List<ScopeItemResponse> exclusions) {

		static VariantResponse from(VariantView variant) {
			return new VariantResponse(variant.code(), TextResponse.from(variant.texts()),
					ScopeItemResponse.from(variant.inclusions()), ScopeItemResponse.from(variant.exclusions()));
		}

	}

	/** Contract schema {@code Service}. */
	record ServiceResponse(String code, String categoryCode, RiskTierResponse riskTier, List<ServiceModel> models,
			boolean illustrative, List<TextResponse> texts, List<VariantResponse> variants,
			List<ScopeItemResponse> inclusions, List<ScopeItemResponse> exclusions, List<UUID> zoneIds) {

		static ServiceResponse from(ServiceView service) {
			return new ServiceResponse(service.code(), service.categoryCode(), RiskTierResponse.from(service.riskTier()),
					service.models(), service.illustrative(), TextResponse.from(service.texts()),
					service.variants().stream().map(VariantResponse::from).toList(),
					ScopeItemResponse.from(service.inclusions()), ScopeItemResponse.from(service.exclusions()),
					service.zoneIds());
		}

	}

	/**
	 * Contract schema {@code ServiceForm}. {@code effectiveFrom} is an ISO 8601 UTC instant
	 * ({@code 2026-12-24T19:00:00Z}), Jackson's default for {@link Instant}, typed so that the OpenAPI
	 * document derived from the code shows the contract's {@code date-time} format. {@code definition}
	 * is the stored definition, both layers, without the editorial {@code needsReview} flags of its
	 * translated texts (as for every catalogue text).
	 */
	record ServiceFormResponse(String serviceCode, int version, UUID versionId, int schemaVersion,
			Instant effectiveFrom, JsonNode definition) {

		static ServiceFormResponse from(ServiceFormView form) {
			Instant effectiveFrom = form.effectiveFrom();
			if (effectiveFrom == null) {
				throw new IllegalStateException("Only a published form version is served");
			}
			return new ServiceFormResponse(form.serviceCode(), form.number(), form.versionId(), form.schemaVersion(),
					effectiveFrom, withoutReviewFlags(form.definition()));
		}

		/** A copy without {@code needsReview}, which only translated texts (in the UI layer) have. */
		static JsonNode withoutReviewFlags(JsonNode definition) {
			JsonNode copy = definition.deepCopy();
			removeReviewFlags(copy.path("ui"));
			return copy;
		}

		private static void removeReviewFlags(JsonNode node) {
			if (node instanceof ObjectNode object) {
				object.remove("needsReview");
			}
			node.forEach(CatalogueResponses.ServiceFormResponse::removeReviewFlags);
		}

	}

}
