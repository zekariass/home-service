package com.homeservice.api.markets.web;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.markets.LegalDocumentNotFoundException;
import com.homeservice.api.markets.LegalDocumentService;
import com.homeservice.api.markets.LegalDocumentType;
import com.homeservice.api.markets.MarketService;
import com.homeservice.api.shared.market.MarketScope;

/** Public legal documents: the version in effect, in one language. */
@RestController
@RequestMapping("/api/v1/markets")
class LegalDocumentController {

	private final MarketService markets;

	private final LegalDocumentService documents;

	LegalDocumentController(MarketService markets, LegalDocumentService documents) {
		this.markets = markets;
		this.documents = documents;
	}

	/** An unknown type, or no version in effect in the language, is a 404 problem. */
	@GetMapping("/{code}/legal-documents/{type}")
	LegalDocumentResponse current(@PathVariable String code, @PathVariable String type, @RequestParam String language) {
		UUID marketId = markets.getActiveMarket(code).id();
		LegalDocumentType documentType = LegalDocumentType.fromPathValue(type)
			.orElseThrow(() -> new LegalDocumentNotFoundException(type, language));
		return LegalDocumentResponse.from(MarketScope.call(marketId, () -> documents.getCurrent(documentType, language)));
	}

}
