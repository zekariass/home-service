package com.homeservice.api.catalogue;

import java.util.Objects;

/**
 * A name in one language.
 *
 * @param language BCP 47 tag, for example {@code am}
 * @param name the name
 * @param needsReview whether the text is AI-written and not yet checked by a native speaker
 */
public record CatalogueName(String language, String name, boolean needsReview) {

	public CatalogueName {
		Objects.requireNonNull(language, "language");
		Objects.requireNonNull(name, "name");
	}

}
