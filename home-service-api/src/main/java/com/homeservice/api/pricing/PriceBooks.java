package com.homeservice.api.pricing;

import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.shared.money.CurrencyDefinitions;

/** Reads and evaluates stored price book versions. Package-private. */
final class PriceBooks {

	private PriceBooks() {
	}

	/**
	 * The price book a version holds.
	 * @throws IllegalStateException if the version is in another format or cannot be read
	 */
	static PriceBook read(ConfigVersion version, CurrencyDefinitions currencies) {
		if (!PricingConfigTypes.PRICE_BOOK.equals(version.type())) {
			throw new IllegalArgumentException("Not a price book version: " + version.ref());
		}
		if (version.schemaVersion() != PriceBookReader.SCHEMA_VERSION) {
			throw new IllegalStateException("Price book " + version.ref() + " is in format " + version.schemaVersion()
					+ ", which this code does not read");
		}
		return PriceBookReader.require(version.content().tree(), currencies, version.ref());
	}

	/** The version and hash a price records. */
	static PriceBookVersion versionOf(ConfigVersion version) {
		return new PriceBookVersion(version.ref(), version.content().hash());
	}

	/** The price of {@code input} by a stored version of the service's price book. */
	static PriceQuote calculate(ConfigVersion version, String serviceCode, PriceInput input,
			CurrencyDefinitions currencies) {
		return calculate(read(version, currencies), version, serviceCode, input);
	}

	/** The price of {@code input} by a price book already read from {@code version}. */
	static PriceQuote calculate(PriceBook book, ConfigVersion version, String serviceCode, PriceInput input) {
		if (!version.key().equals(serviceCode)) {
			throw new IllegalArgumentException("Price book " + version.ref() + " is not the price book of " + serviceCode);
		}
		return PriceCalculator.calculate(book, versionOf(version), serviceCode, input);
	}

}
