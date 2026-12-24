package com.homeservice.api.administration.versioning;

import com.homeservice.api.shared.statemachine.Actor;

/**
 * Decides whether a staff member may approve a configuration version, on top of the lifecycle's
 * own maker-checker rule (the approver is never the version's maker, see
 * {@link ConfigVersionLifecycle#APPROVER_IS_NOT_MAKER}).
 * <p>
 * The identity and access module (P0.12) is expected to implement it with its roles,
 * market-scoped permissions and maker-checker primitive, as a Spring bean. Until a bean exists,
 * {@link ConfigVersions} lets any staff member other than the maker approve.
 */
@FunctionalInterface
public interface ConfigApprovalAuthority {

	/**
	 * Checks that {@code approver} may approve {@code version}.
	 * @throws ConfigApprovalDeniedException if not
	 */
	void checkMayApprove(Actor approver, ConfigVersion version);

}
