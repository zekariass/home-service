package com.homeservice.api.markets;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/** The legal documents a market publishes by version and language (Design §13.1). */
public enum LegalDocumentType {

	TERMS, PRIVACY_NOTICE, PROVIDER_AGREEMENT;

	/** The type's value in API paths, for example {@code privacy-notice}. */
	public String pathValue() {
		return name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	/** The type with this path value, if any. */
	public static Optional<LegalDocumentType> fromPathValue(String value) {
		return Arrays.stream(values()).filter(type -> type.pathValue().equals(value)).findFirst();
	}

}
