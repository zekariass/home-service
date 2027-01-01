package com.homeservice.api.ledger;

import java.util.List;
import java.util.Objects;

import com.homeservice.api.markets.PayoutsSettings;
import com.homeservice.api.markets.SettingsText;

/**
 * One of the market's ENABLED payout channels, as a provider chooses it (ledger.yaml
 * PayoutChannel): never its adapter or credentials.
 *
 * @param code the channel's code in the market's {@code payouts} settings
 * @param kind how it pays
 * @param names its names in the market's languages
 * @param institutions the institutions it pays to; empty when a method needs none
 */
public record PayoutChannelView(String code, PayoutsSettings.Kind kind, List<SettingsText> names,
		List<PayoutInstitution> institutions) {

	public PayoutChannelView {
		Objects.requireNonNull(code, "code");
		Objects.requireNonNull(kind, "kind");
		names = List.copyOf(names);
		institutions = List.copyOf(institutions);
	}

	/** Whether a payout method on this channel must name one of its institutions. */
	public boolean institutionRequired() {
		return !this.institutions.isEmpty();
	}

}
