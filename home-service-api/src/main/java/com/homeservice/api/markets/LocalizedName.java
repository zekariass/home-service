package com.homeservice.api.markets;

/**
 * A name or label in one language.
 *
 * @param languageCode BCP 47 tag, for example {@code am}
 * @param name the text
 * @param needsReview whether the text is AI-written and not yet checked by a native speaker
 */
public record LocalizedName(String languageCode, String name, boolean needsReview) {

}
