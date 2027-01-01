package com.homeservice.api.ledger.web;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Who calls the ledger API, and what they may do (ledger.yaml, AUDIENCES): providers read their own
 * earnings in the market their token names; staff need a permission in the market named by
 * {@code X-Market}.
 * <p>
 * OPEN-QUESTION: (P1.F0-C, ledger.yaml Q5) which roles hold these permissions. Placeholder: the
 * proposed codes below, which no role holds until identity's roles are seeded.
 */
@Component
class LedgerCallers {

	static final Permission VIEW_EARNINGS = Permission.of("ledger.view-earnings");

	static final Permission HOLD_EARNINGS = Permission.of("ledger.hold-earnings");

	static final Permission REVERSE_EARNINGS = Permission.of("ledger.reverse-earnings");

	static final Permission APPROVE_EARNING_REVERSALS = Permission.of("ledger.approve-earning-reversals");

	private final MarketPermissions permissions;

	LedgerCallers(MarketPermissions permissions) {
		this.permissions = permissions;
	}

	/** The signed-in provider's account ID; 403 for customers and staff. */
	UUID provider() {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		if (user.type() != PrincipalType.PROVIDER) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

	/**
	 * The signed-in staff user, in the market named by X-Market (400 without it), who must hold
	 * every permission given there (403 otherwise).
	 */
	UUID staff(Permission... required) {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new LedgerMarketHeaderRequiredException();
		}
		for (Permission permission : required) {
			this.permissions.require(permission);
		}
		return user.id();
	}

	static int limit(@Nullable Integer limit) {
		return (limit == null) ? 50 : limit;
	}

}
