package com.homeservice.api.catalogue.persistence;

import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import org.jspecify.annotations.Nullable;

/**
 * A name and description in one language, a row of one of the {@code *_texts} tables. Element of
 * a market-scoped entity's {@code texts} collection: no market of its own, read and written only
 * through its owner.
 */
@Embeddable
public class TranslatedText {

	/** BCP 47 tag, a {@code languages} code. */
	@Column(name = "language_code", nullable = false, length = 35)
	private String languageCode;

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "description", nullable = false)
	private String description;

	/** Whether the text is AI-written and not yet checked by a native speaker. */
	@Column(name = "needs_review", nullable = false)
	private boolean needsReview;

	/** For JPA. */
	protected TranslatedText() {
		this.languageCode = "";
		this.name = "";
		this.description = "";
	}

	public TranslatedText(String languageCode, String name, String description, boolean needsReview) {
		this.languageCode = Objects.requireNonNull(languageCode, "languageCode");
		this.name = Objects.requireNonNull(name, "name");
		this.description = Objects.requireNonNull(description, "description");
		this.needsReview = needsReview;
	}

	public String getLanguageCode() {
		return languageCode;
	}

	public String getName() {
		return name;
	}

	public String getDescription() {
		return description;
	}

	public boolean isNeedsReview() {
		return needsReview;
	}

	@Override
	public boolean equals(@Nullable Object other) {
		return other instanceof TranslatedText that && languageCode.equals(that.languageCode) && name.equals(that.name)
				&& description.equals(that.description) && needsReview == that.needsReview;
	}

	@Override
	public int hashCode() {
		return Objects.hash(languageCode, name, description, needsReview);
	}

}
