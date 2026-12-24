package com.homeservice.api.catalogue.web;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.catalogue.CatalogueService;
import com.homeservice.api.catalogue.ServiceFormNotFoundException;
import com.homeservice.api.catalogue.ServiceForms;
import com.homeservice.api.catalogue.web.CatalogueResponses.CategoryListResponse;
import com.homeservice.api.catalogue.web.CatalogueResponses.ServiceFormResponse;
import com.homeservice.api.catalogue.web.CatalogueResponses.ServiceResponse;
import com.homeservice.api.catalogue.web.CatalogueResponses.ServiceSummaryListResponse;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Public, read-only catalogue of an active market. The path names the market, so each endpoint
 * enters its scope before the service's transaction starts. Unknown or inactive markets and
 * services are answered with 404 problems.
 */
@RestController
@RequestMapping("/api/v1/markets/{code}/catalogue")
class CatalogueController {

	private final MarketService markets;

	private final CatalogueService catalogue;

	private final ServiceForms forms;

	CatalogueController(MarketService markets, CatalogueService catalogue, ServiceForms forms) {
		this.markets = markets;
		this.catalogue = catalogue;
		this.forms = forms;
	}

	@GetMapping("/categories")
	CategoryListResponse listCategories(@PathVariable String code) {
		UUID marketId = markets.getActiveMarket(code).id();
		return CategoryListResponse.from(MarketScope.call(marketId, catalogue::findActiveCategories));
	}

	@GetMapping("/services")
	ServiceSummaryListResponse listServices(@PathVariable String code,
			@RequestParam(name = "category", required = false) @Nullable String category,
			@RequestParam(name = "zoneId", required = false) @Nullable UUID zoneId) {
		UUID marketId = markets.getActiveMarket(code).id();
		return ServiceSummaryListResponse
			.from(MarketScope.call(marketId, () -> catalogue.findActiveServices(category, zoneId)));
	}

	@GetMapping("/services/{serviceCode}")
	ServiceResponse getService(@PathVariable String code, @PathVariable String serviceCode) {
		UUID marketId = markets.getActiveMarket(code).id();
		return ServiceResponse.from(MarketScope.call(marketId, () -> catalogue.getActiveService(serviceCode)));
	}

	/** The form in effect of an active service. */
	@GetMapping("/services/{serviceCode}/form")
	ServiceFormResponse getServiceForm(@PathVariable String code, @PathVariable String serviceCode) {
		UUID marketId = markets.getActiveMarket(code).id();
		return ServiceFormResponse.from(MarketScope.call(marketId, () -> {
			catalogue.getActiveService(serviceCode);
			return forms.findFormInEffect(serviceCode)
				.orElseThrow(() -> new ServiceFormNotFoundException("No form in effect for " + serviceCode));
		}));
	}

}
