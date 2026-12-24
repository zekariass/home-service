package com.homeservice.api.markets.persistence;

import java.time.Instant;
import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.homeservice.api.markets.LegalDocumentType;
import com.homeservice.api.shared.persistence.MarketScopedEntity;

/**
 * One language of one version of a legal document (Design §13.1). Market-scoped. A published text
 * is never changed, so the entity has no mutators: a change is a new {@code documentVersion}.
 */
@Entity
@Table(name = "legal_documents")
public class LegalDocumentEntity extends MarketScopedEntity {

	@Enumerated(EnumType.STRING)
	@Column(name = "document_type", nullable = false, length = 30, updatable = false)
	private @Nullable LegalDocumentType documentType;

	/** The document's version number, 1, 2, 3 and so on (not the optimistic-lock version). */
	@Column(name = "document_version", nullable = false, updatable = false)
	private int documentVersion;

	@Column(name = "language_code", nullable = false, length = 35, updatable = false)
	private String languageCode;

	@Column(name = "title", nullable = false, updatable = false)
	private String title;

	@Column(name = "body", nullable = false, updatable = false)
	private String body;

	@Column(name = "effective_from", nullable = false, updatable = false)
	private @Nullable Instant effectiveFrom;

	/** For JPA. */
	protected LegalDocumentEntity() {
		this.languageCode = "";
		this.title = "";
		this.body = "";
	}

	public LegalDocumentEntity(LegalDocumentType documentType, int documentVersion, String languageCode, String title,
			String body, Instant effectiveFrom) {
		if (documentVersion < 1) {
			throw new IllegalArgumentException("Document versions start at 1");
		}
		this.documentType = Objects.requireNonNull(documentType, "documentType");
		this.documentVersion = documentVersion;
		this.languageCode = Objects.requireNonNull(languageCode, "languageCode");
		this.title = Objects.requireNonNull(title, "title");
		this.body = Objects.requireNonNull(body, "body");
		this.effectiveFrom = Objects.requireNonNull(effectiveFrom, "effectiveFrom");
	}

	public LegalDocumentType getDocumentType() {
		return Objects.requireNonNull(documentType, "documentType");
	}

	public int getDocumentVersion() {
		return documentVersion;
	}

	public String getLanguageCode() {
		return languageCode;
	}

	public String getTitle() {
		return title;
	}

	public String getBody() {
		return body;
	}

	public Instant getEffectiveFrom() {
		return Objects.requireNonNull(effectiveFrom, "effectiveFrom");
	}

}
