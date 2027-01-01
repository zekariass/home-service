package com.homeservice.api.shared.access;

import java.util.Set;
import java.util.UUID;

/**
 * The signed-in staff user's access (Design §9.2), implemented by the identity module. Permissions
 * are read from the database on every call, as identity's {@code MarketPermissions} does.
 */
public interface StaffAccess {

	/**
	 * The signed-in staff user's ID.
	 * @throws RuntimeException identity's 401 problem if no one is signed in, its 403 problem for a
	 * customer or provider
	 */
	UUID requireStaffUser();

	/**
	 * Whether the signed-in user is an active staff user holding the permission in the current
	 * market.
	 * @throws com.homeservice.api.shared.market.MarketScopeRequiredException without a current
	 * market
	 */
	boolean holds(String permission);

	/**
	 * The markets in which the signed-in user, an active staff user, holds the permission; empty for
	 * anyone else. Reads every market of the cell, so it needs no current market.
	 */
	Set<UUID> marketsWhereHeld(String permission);

	/**
	 * Whether the signed-in user is the owner account: the one staff identity that the cell's
	 * deployment configuration names (Plan D16). It is not a permission and no role grants it.
	 * False when the configuration names no owner.
	 */
	boolean isOwnerAccount();

	/**
	 * Requires a recent sign-in with a second factor (Design §9.2, markets.yaml Q2).
	 * @throws RuntimeException identity's 401 {@code step-up-required} problem otherwise
	 */
	void requireRecentMultiFactorSignIn();

}
