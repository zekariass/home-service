package com.homeservice.api.markets.persistence;

import java.util.Objects;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import org.jspecify.annotations.Nullable;

/**
 * A name (or label) in one language, as a row of one of the {@code *_names} tables. Element of a
 * market-scoped entity's {@code names} collection: it has no market of its own and is only read
 * and written through its owner.
 */
@Embeddable
public class TranslatedName {

	/** BCP 47 tag, a {@code languages} code. */
	@Column(name = "language_code", nullable = false, length = 35)
	private String languageCode;

	@Column(name = "name", nullable = false)
	private String name;

	/** Whether the text is AI-written and not yet checked by a native speaker. */
	@Column(name = "needs_review", nullable = false)
	private boolean needsReview;

	/** For JPA. */
	protected TranslatedName() {
		this.languageCode = "";
		this.name = "";
	}

	public TranslatedName(String languageCode, String name, boolean needsReview) {
		this.languageCode = Objects.requireNonNull(languageCode, "languageCode");
		this.name = Objects.requireNonNull(name, "name");
		this.needsReview = needsReview;
	}

	public String getLanguageCode() {
		return languageCode;
	}

	public String getName() {
		return name;
	}

	public boolean isNeedsReview() {
		return needsReview;
	}

	/** Value equality, so that a name collection is a proper set. */
	@Override
	public boolean equals(@Nullable Object other) {
		return other instanceof TranslatedName that && languageCode.equals(that.languageCode) && name.equals(that.name)
				&& needsReview == that.needsReview;
	}

	@Override
	public int hashCode() {
		return Objects.hash(languageCode, name, needsReview);
	}

}
