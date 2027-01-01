package com.homeservice.api.markets;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The {@code tax} section (markets.yaml TaxSettingsContent). Modelled so versions read back as the
 * contract says; writes are refused until its validation is built (P1.Y1-2b).
 * <p>
 * OPEN-QUESTION: P1.Y0-C Q6 and decision D6 (tax), https://github.com/zekariass/home-service/pull/109.
 */
public record TaxSettings(String section, Boolean illustrative, TaxSeller seller, List<MarketTax> taxes)
		implements MarketSettingsContent {

	/** TaxSeller: the platform's legal entity in the market, a business's details. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record TaxSeller(String legalName, @Nullable String taxRegistrationNumber) {

	}

	/** AdminTax. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record MarketTax(String code, Kind kind, List<SettingsText> names, String ratePercent, AppliesTo appliesTo,
			Boolean includedInPrice, @Nullable SettingsRoundingMode roundingMode, Boolean active) {

	}

	public enum Kind {

		VAT, WITHHOLDING, OTHER

	}

	public enum AppliesTo {

		CUSTOMER_CHARGES, PROVIDER_PAYOUTS

	}

}
