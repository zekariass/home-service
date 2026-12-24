package com.homeservice.api.administration.versionstore;

import java.util.UUID;

import com.homeservice.api.administration.versioning.ConfigApprovalAuthority;
import com.homeservice.api.administration.versioning.ConfigApprovalDeniedException;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * PROVISIONAL: any staff member who is not one of the version's makers may approve it, in the
 * version's own market. The lifecycle table and the database already refuse non-staff approvers
 * and makers; this adds the market check and nothing else.
 * <p>
 * OPEN-QUESTION: which staff may approve which configuration type in which market
 * (https://github.com/zekariass/home-service/issues/22). P0.12 replaces this bean with its own
 * {@link ConfigApprovalAuthority} built on roles and market-scoped permissions; if both exist,
 * the services use P0.12's.
 */
final class ProvisionalConfigApprovalAuthority implements ConfigApprovalAuthority {

	@Override
	public void checkMayApprove(Actor approver, ConfigVersion version) {
		if (approver.type() != ActorType.STAFF) {
			throw new ConfigApprovalDeniedException("Only staff may approve configuration");
		}
		UUID current = MarketScope.require();
		if (!current.equals(version.marketId())) {
			throw new ConfigApprovalDeniedException(
					"Config version %s belongs to market %s, not the current market %s".formatted(version.id(),
							version.marketId(), current));
		}
	}

}
