package com.homeservice.api.markets;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.homeservice.api.shared.access.StaffAccess;
import org.springframework.stereotype.Component;

/**
 * Who may do what in market set-up (markets.yaml, AUDIENCES AND PATHS), through identity's
 * {@link StaffAccess}. A permission is checked in the market, which must be the current market.
 * <p>
 * Decision register, Market set-up Q1 (accepted): super admins set up markets, so these permissions
 * belong in the super admin role (roles are configured, not seeded); a finance lead approves money
 * settings (the settings slice).
 * OPEN-QUESTION (P1.Y0-C Q1, https://github.com/zekariass/home-service/pull/109): role assignments
 * belong to one market, and the design does not say how a permission of no market (creating a
 * market) or of a market with no assignments yet is held. Placeholder: {@value #CREATE_MARKETS}
 * is held by whoever holds it in any market of the cell; in a DRAFT market, which has no role
 * assignments yet, a set-up permission is also held by whoever holds both
 * {@value #CREATE_MARKETS} and that permission in some market of the cell (the super admins), so a
 * new market can be set up at all. In a LIVE market only the market's own grants count.
 */
@Component
class MarketSetupAccess {

	static final String CREATE_MARKETS = "markets.create-markets";

	static final String VIEW_SETUP = "markets.view-setup";

	static final String MANAGE_SETUP = "markets.manage-setup";

	static final String PUBLISH_SETTINGS = "markets.publish-settings";

	/**
	 * Approve or reject a settings version awaiting approval (maker-checker). Decision register,
	 * Market set-up Q1 (accepted): a finance lead approves money settings; which role holds it is
	 * role configuration.
	 */
	static final String APPROVE_SETTINGS = "markets.approve-settings";

	static final String RECORD_PACK_EVIDENCE = "markets.record-pack-evidence";

	static final String REQUEST_GO_LIVE = "markets.request-go-live";

	private final StaffAccess access;

	MarketSetupAccess(StaffAccess access) {
		this.access = access;
	}

	UUID staff() {
		return this.access.requireStaffUser();
	}

	boolean canCreateMarkets() {
		return !this.access.marketsWhereHeld(CREATE_MARKETS).isEmpty();
	}

	/** The markets in which the caller holds {@code markets.view-setup} through the market's own grants. */
	java.util.Set<UUID> marketsWhereHeldViewSetup() {
		return this.access.marketsWhereHeld(VIEW_SETUP);
	}

	/** Whether the caller holds the permission in the current market, whose status is given. */
	boolean holds(MarketStatus status, String permission) {
		if (this.access.holds(permission)) {
			return true;
		}
		return status == MarketStatus.DRAFT && canCreateMarkets()
				&& !this.access.marketsWhereHeld(permission).isEmpty();
	}

	/**
	 * Of the given markets of this cell, each with its status, those in which the caller holds the
	 * permission, by the rule of {@link #holds}, without entering their scopes: for the lists across
	 * the markets of this cell.
	 */
	Set<UUID> holdingIn(Map<UUID, MarketStatus> markets, String permission) {
		Set<UUID> held = this.access.marketsWhereHeld(permission);
		boolean draftGrant = !held.isEmpty() && canCreateMarkets();
		return markets.entrySet()
			.stream()
			.filter(market -> held.contains(market.getKey())
					|| (market.getValue() == MarketStatus.DRAFT && draftGrant))
			.map(Map.Entry::getKey)
			.collect(Collectors.toSet());
	}

	/** Requires every permission in the current market: 403 without a problem type otherwise. */
	void require(MarketStatus status, String... permissions) {
		for (String permission : permissions) {
			if (!holds(status, permission)) {
				throw MarketSetupException.permissionDenied();
			}
		}
	}

	boolean isOwnerAccount() {
		return this.access.isOwnerAccount();
	}

	void requireRecentMultiFactorSignIn() {
		this.access.requireRecentMultiFactorSignIn();
	}

}
