package com.homeservice.api.markets;

import java.time.Instant;

/**
 * One language of one version of a legal document.
 *
 * @param type terms, privacy notice or provider agreement
 * @param documentVersion the version number, 1, 2, 3 and so on
 * @param languageCode BCP 47 tag of the text
 * @param title title
 * @param body the full text, as published
 * @param effectiveFrom when this version took or takes effect
 */
public record LegalDocumentView(LegalDocumentType type, int documentVersion, String languageCode, String title,
		String body, Instant effectiveFrom) {

}
