package com.homeservice.api.markets;

import java.util.List;

/**
 * A legal document section, {@code legal-terms}, {@code legal-privacy-notice} or
 * {@code legal-provider-agreement} (markets.yaml LegalDocumentSettingsContent): the texts by
 * language. The section's version number is the document's version.
 */
public record LegalDocumentSettings(String section, List<LegalText> texts) implements MarketSettingsContent {

	/** AdminLegalDocumentText. */
	public record LegalText(String language, String title, String body, Boolean needsReview) {

	}

}
