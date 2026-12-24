package com.homeservice.api.communications;

import java.util.Locale;

/**
 * Language codes as the platform stores them: the primary language subtag of a BCP 47 tag, lower
 * case, as in the markets module's {@code languages} table ({@code am}, {@code en}). A region or
 * script is dropped, so {@code am-ET} is {@code am}.
 */
final class LanguageCodes {

	private LanguageCodes() {
	}

	/**
	 * @throws IllegalArgumentException if the tag has no language subtag
	 */
	static String normalise(String tag) {
		String language = Locale.forLanguageTag(tag.trim()).getLanguage();
		if (language.isEmpty()) {
			throw new IllegalArgumentException("Not a BCP 47 language tag: " + tag);
		}
		return language;
	}

}
