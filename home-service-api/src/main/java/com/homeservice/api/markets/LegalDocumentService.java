package com.homeservice.api.markets;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.homeservice.api.markets.persistence.LegalDocumentRepository;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Published API: the current market's legal documents by version and language (Design §13.1).
 * Works in the caller's {@link MarketScope}; "now" comes from the injected {@code Clock}.
 */
@Service
public class LegalDocumentService {

	private final LegalDocumentRepository documents;

	private final Clock clock;

	LegalDocumentService(LegalDocumentRepository documents, Clock clock) {
		this.documents = documents;
		this.clock = clock;
	}

	/**
	 * The current version of a document in a language: the highest version of the type in effect
	 * now, in that language.
	 * <p>
	 * OPEN-QUESTION (P0.13 PR, "legal documents"): when the current version is not yet available in
	 * the requested language, nothing is returned rather than an older version or another
	 * language. Which text binds a user in that case is a legal question.
	 */
	@Transactional(readOnly = true)
	public Optional<LegalDocumentView> findCurrent(LegalDocumentType type, String languageCode) {
		MarketScope.require();
		Instant now = clock.instant();
		return documents.findCurrentVersion(type, now)
			.flatMap(version -> documents.findByDocumentTypeAndDocumentVersionAndLanguageCode(type, version, languageCode))
			.filter(document -> !document.getEffectiveFrom().isAfter(now))
			.map(MarketViews::of);
	}

	/**
	 * The current version of a document in a language.
	 * @throws LegalDocumentNotFoundException if there is none (see {@link #findCurrent})
	 */
	@Transactional(readOnly = true)
	public LegalDocumentView getCurrent(LegalDocumentType type, String languageCode) {
		return findCurrent(type, languageCode)
			.orElseThrow(() -> new LegalDocumentNotFoundException(type.pathValue(), languageCode));
	}

}
