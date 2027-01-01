package com.homeservice.api.markets;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The {@code payouts} section (markets.yaml PayoutsSettingsContent). Modelled so versions read back
 * as the contract says; writes are refused until its validation is built (P1.Y1-2b).
 */
public record PayoutsSettings(String section, List<PayoutChannel> channels) implements MarketSettingsContent {

	/** AdminPayoutChannel; a BANK_FILE channel may have no credentials. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record PayoutChannel(String code, Kind kind, List<SettingsText> names, String adapter, Boolean enabled,
			@Nullable SecretReference credentials) {

	}

	public enum Kind {

		GATEWAY_TRANSFER, MOBILE_MONEY, BANK_TRANSFER, BANK_FILE

	}

}
