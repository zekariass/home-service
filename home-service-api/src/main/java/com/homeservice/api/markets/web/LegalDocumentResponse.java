package com.homeservice.api.markets.web;

import com.homeservice.api.markets.LegalDocumentView;

/**
 * Contract schema {@code LegalDocument}. {@code effectiveFrom} is an ISO 8601 UTC instant, written
 * out here rather than left to the JSON mapper's date settings.
 */
record LegalDocumentResponse(String type, int version, String language, String title, String body,
		String effectiveFrom) {

	static LegalDocumentResponse from(LegalDocumentView document) {
		return new LegalDocumentResponse(document.type().pathValue(), document.documentVersion(),
				document.languageCode(), document.title(), document.body(), document.effectiveFrom().toString());
	}

}
