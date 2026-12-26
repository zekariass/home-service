package com.homeservice.api.assignment.web;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Who calls the assignment API, and what they may do: staff need a permission in the market named
 * by {@code X-Market} (assignment.yaml, "Permissions").
 */
@Component
class AssignmentCallers {

	static final Permission SEARCH_CANDIDATES = Permission.of("assignment.search-candidates");

	static final Permission VIEW_ASSIGNMENTS = Permission.of("assignment.view-assignments");

	/** Booking's permission, needed as well for a search for a booking request. */
	static final Permission MANAGE_ASSIGNMENTS = Permission.of("assignment.manage-assignments");

	static final Permission OVERRIDE_RECOMMENDATIONS = Permission.of("assignment.override-recommendations");

	static final Permission VIEW_PROVIDER_PAY = Permission.of("assignment.view-provider-pay");

	static final Permission VIEW_REQUESTS = Permission.of("booking.view-requests");

	/** The provider module's permission that shows vetting checks (provider Q25). */
	static final Permission VIEW_VETTING_DETAILS = Permission.of("provider.view-vetting-details");

	private final MarketPermissions permissions;

	AssignmentCallers(MarketPermissions permissions) {
		this.permissions = permissions;
	}

	/** The signed-in staff user, who must hold the permission in the market named by X-Market. */
	UUID staff(Permission permission) {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
		this.permissions.require(permission);
		return user.id();
	}

	/** Also requires this permission of the staff user already checked. */
	void require(Permission permission) {
		this.permissions.require(permission);
	}

	boolean has(Permission permission) {
		return this.permissions.has(permission);
	}

}
