package com.homeservice.api.markets.web;

import java.time.Instant;

import com.homeservice.api.markets.LegalDocumentType;
import com.homeservice.api.markets.LegalDocumentView;

/**
 * Contract schema {@code LegalDocument}. {@code type} serialises as its path value (for example
 * {@code privacy-notice}, see {@link LegalDocumentType#pathValue()}), and {@code effectiveFrom} as an
 * ISO 8601 UTC instant ({@code 2027-01-01T00:00:00Z}), Jackson's default for {@link Instant}. Both
 * are typed, so the OpenAPI document derived from the code shows the contract's enum and
 * {@code date-time} format.
 */
record LegalDocumentResponse(LegalDocumentType type, int version, String language, String title, String body,
		Instant effectiveFrom) {

	static LegalDocumentResponse from(LegalDocumentView document) {
		return new LegalDocumentResponse(document.type(), document.documentVersion(), document.languageCode(),
				document.title(), document.body(), document.effectiveFrom());
	}

}
