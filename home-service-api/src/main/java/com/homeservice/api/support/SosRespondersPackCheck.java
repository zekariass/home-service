package com.homeservice.api.support;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.markets.MarketPackCheck;
import com.homeservice.api.markets.MarketPackItem;
import com.homeservice.api.markets.MarketPackView;

/**
 * The AUTOMATIC Market Pack item SOS_RESPONDERS_ASSIGNED (support.yaml, NOBODY TO ANSWER; Design
 * §13.4): so that no alert is raised into a market where nobody may answer it, the item passes only
 * when at least one active staff user in the market holds both {@link SosPermissions#VIEW_ALERTS}
 * and {@link SosPermissions#RESPOND}, read through identity's published API. It fails with
 * {@code no_sos_responder} otherwise. Runs in the market's scope inside the Market Pack's
 * transaction: a plain read, no lock.
 */
@Component
class SosRespondersPackCheck implements MarketPackCheck {

	static final String NO_RESPONDER = "no_sos_responder";

	private final MarketPermissions permissions;

	SosRespondersPackCheck(MarketPermissions permissions) {
		this.permissions = permissions;
	}

	@Override
	public Set<MarketPackItem> items() {
		return Set.of(MarketPackItem.SOS_RESPONDERS_ASSIGNED);
	}

	@Override
	public List<MarketPackView.Failure> evaluate(MarketPackItem item, UUID marketId) {
		return this.permissions.anyStaffHoldsAll(SosPermissions.VIEW_ALERTS, SosPermissions.RESPOND) ? List.of()
				: List.of(MarketPackView.Failure.of(NO_RESPONDER));
	}

}
