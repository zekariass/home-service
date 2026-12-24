package com.homeservice.api.administration.versionstore;

import com.homeservice.api.administration.versioning.ConfigApprovalAuthority;
import com.homeservice.api.administration.versioning.ConfigApprovalDeniedException;
import com.homeservice.api.administration.versioning.ConfigVersion;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.shared.statemachine.ActorType;

/**
 * PROVISIONAL: any staff member other than the version's makers may approve it. There is no
 * market membership check yet, because staff are not yet assigned to markets (P0.12): the version
 * is always loaded in the caller's market scope, so the approver acts in the version's market,
 * but nothing checks that the approver belongs to that market. The lifecycle table and the
 * database already refuse non-staff approvers and makers; this repeats the staff check and adds
 * nothing else.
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
	}

}
