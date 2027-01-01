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
import com.homeservice.api.identity.StepUpVerification;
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

	// OPEN-QUESTION: (P1.F2-C, ledger.yaml Q10) which roles hold the payout permissions.
	// Placeholder: the proposed codes, which no role holds until identity's roles are seeded.

	static final Permission VIEW_PAYOUTS = Permission.of("ledger.view-payouts");

	static final Permission CREATE_PAYOUT_BATCHES = Permission.of("ledger.create-payout-batches");

	static final Permission APPROVE_PAYOUT_BATCHES = Permission.of("ledger.approve-payout-batches");

	static final Permission PAY_PAYOUT_BATCHES = Permission.of("ledger.pay-payout-batches");

	private final MarketPermissions permissions;

	private final StepUpVerification stepUp;

	LedgerCallers(MarketPermissions permissions, StepUpVerification stepUp) {
		this.permissions = permissions;
		this.stepUp = stepUp;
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
	 * The signed-in provider's account ID, for a sensitive action (Design §15.10: changing the
	 * payout account): 403 for customers and staff, 401 step-up-required without a fresh step-up.
	 */
	UUID providerWithFreshStepUp() {
		UUID accountId = provider();
		this.stepUp.require();
		return accountId;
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
