package com.homeservice.api.promotions;

import java.util.Objects;

/**
 * A promotion's name in one language.
 *
 * @param language BCP 47 tag, for example {@code en}
 * @param name the name
 */
public record PromotionName(String language, String name) {

	public PromotionName {
		Objects.requireNonNull(language, "language");
		Objects.requireNonNull(name, "name");
	}

}
