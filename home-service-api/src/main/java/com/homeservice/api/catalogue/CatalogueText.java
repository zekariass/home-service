package com.homeservice.api.catalogue;

import java.util.Objects;

/**
 * The name and description of a catalogue entry in one language.
 *
 * @param language BCP 47 tag, for example {@code am}
 * @param name the name
 * @param description the description
 * @param needsReview whether the text is AI-written and not yet checked by a native speaker
 */
public record CatalogueText(String language, String name, String description, boolean needsReview) {

	public CatalogueText {
		Objects.requireNonNull(language, "language");
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(description, "description");
	}

}
