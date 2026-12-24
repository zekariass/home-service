package com.homeservice.api.provider.web;

import org.springframework.stereotype.Component;

import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.provider.ProviderAccess;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

/**
 * The provider permissions of provider.yaml ("Permissions", Q1) and the checks every staff
 * operation starts with: customers and providers are refused first (403), staff must name a
 * market (400) and hold the operation's permission in it (403).
 */
@Component
class StaffAccess {

	static final Permission VIEW_PROVIDERS = Permission.of("provider.view-providers");

	static final Permission MANAGE_PROVIDERS = Permission.of("provider.manage-providers");

	static final Permission MANAGE_PIPELINE = Permission.of("provider.manage-pipeline");

	static final Permission VIEW_IDENTITY_DOCUMENTS = Permission.of("provider.view-identity-documents");

	static final Permission VIEW_VETTING_DETAILS = Permission.of("provider.view-vetting-details");

	static final Permission MANAGE_VETTING = Permission.of("provider.manage-vetting");

	static final Permission VIEW_HOME_LOCATION = Permission.of("provider.view-home-location");

	private final MarketPermissions permissions;

	StaffAccess(MarketPermissions permissions) {
		this.permissions = permissions;
	}

	/** The signed-in staff user as an actor, after the checks, holding every permission given. */
	Caller require(Permission... required) {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
		for (Permission permission : required) {
			this.permissions.require(permission);
		}
		return new Caller(Actor.staff(user.id().toString()), access());
	}

	/** Like {@link #require}, for operations open to either of two permissions (checked further by the service). */
	Caller requireAny(Permission first, Permission second) {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
		if (!this.permissions.has(first)) {
			this.permissions.require(second);
		}
		return new Caller(Actor.staff(user.id().toString()), access());
	}

	private ProviderAccess access() {
		return new ProviderAccess(this.permissions.has(VIEW_PROVIDERS), this.permissions.has(MANAGE_PROVIDERS),
				this.permissions.has(MANAGE_PIPELINE), this.permissions.has(VIEW_IDENTITY_DOCUMENTS),
				this.permissions.has(VIEW_VETTING_DETAILS), this.permissions.has(MANAGE_VETTING),
				this.permissions.has(VIEW_HOME_LOCATION));
	}

	record Caller(Actor actor, ProviderAccess access) {
	}

}
