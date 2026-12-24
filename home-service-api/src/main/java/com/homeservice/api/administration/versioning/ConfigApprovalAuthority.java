package com.homeservice.api.administration.versioning;

import com.homeservice.api.shared.statemachine.Actor;

/**
 * Decides whether a staff member may approve a configuration version, on top of the lifecycle's
 * own maker-checker rule (the approver is never the version's maker, see
 * {@link ConfigVersionLifecycle#APPROVER_IS_NOT_MAKER}).
 * <p>
 * The approval always runs in the version's market (its {@code MarketScope}); an implementation
 * checks the approver's permission for {@link ConfigVersion#marketId()}.
 * <p>
 * OPEN-QUESTION: which staff may approve which configuration type in which market is undecided
 * (https://github.com/zekariass/home-service/issues/22). The identity and access module (P0.12)
 * is expected to implement this interface as a Spring bean with its roles, market-scoped
 * permissions and maker-checker primitive. Until then the administration module registers a
 * provisional bean that lets any staff member who is not a maker approve.
 */
@FunctionalInterface
public interface ConfigApprovalAuthority {

	/**
	 * Checks that {@code approver} may approve {@code version}.
	 * @throws ConfigApprovalDeniedException if not
	 */
	void checkMayApprove(Actor approver, ConfigVersion version);

}
