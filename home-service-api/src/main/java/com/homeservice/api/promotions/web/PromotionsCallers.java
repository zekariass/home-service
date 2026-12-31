package com.homeservice.api.promotions.web;

import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;

import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Who may call the promotions operations (promotions.yaml AUDIENCES AND PATHS): the signed-in
 * CUSTOMER, in the market of their token, on {@code /api/v1/invoices/{invoiceId}/discounts...} and
 * {@code /api/v1/customer/service-credits} (staff and provider tokens are 403), and staff with each operation's permissions in the market
 * named by {@code X-Market} on {@code /api/v1/admin/...} (400 without the header, 403 without the
 * permissions). A manage permission never implies a view permission.
 * <p>
 * OPEN-QUESTION (P1.Q0-C, Q1; https://github.com/zekariass/home-service/pull/98): which roles hold
 * these permissions is open. Placeholder: the contract's proposed codes, held through whatever
 * roles the owner configures.
 * <p>
 * OPEN-QUESTION (P1.Q0-C, Q21; https://github.com/zekariass/home-service/pull/98): who may apply
 * codes. Placeholder: only the signed-in payer, never a payment-link holder or staff on the
 * customer's behalf.
 */
@Component
class PromotionsCallers {

	static final Permission VIEW_PROMOTIONS = Permission.of("promotions.view-promotions");

	static final Permission MANAGE_PROMOTIONS = Permission.of("promotions.manage-promotions");

	static final Permission APPROVE_PROMOTIONS = Permission.of("promotions.approve-promotions");

	static final Permission VIEW_INVOICES = Permission.of("billing.view-invoices");

	static final Permission VIEW_SERVICE_CREDITS = Permission.of("promotions.view-service-credits");

	static final Permission GRANT_SERVICE_CREDITS = Permission.of("promotions.grant-service-credits");

	static final Permission APPROVE_SERVICE_CREDITS = Permission.of("promotions.approve-service-credits");

	/** fulfilment.yaml IdempotencyKey's pattern. */
	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9-]{16,64}");

	private final MarketPermissions permissions;

	PromotionsCallers(MarketPermissions permissions) {
		this.permissions = permissions;
	}

	/** The signed-in staff user as an actor, after the checks, holding every permission given. */
	Actor staff(Permission... required) {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new PromotionsMarketHeaderRequiredException();
		}
		for (Permission permission : required) {
			this.permissions.require(permission);
		}
		return Actor.staff(user.id().toString());
	}

	/** The signed-in customer, acting in the market of their token; 403 for anyone else. */
	static UUID customer() {
		AuthenticatedUser user = CurrentUser.require();
		if (user.type() != PrincipalType.CUSTOMER || MarketScope.current().isEmpty()) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

	/** @throws PromotionsBadRequestException for a key that does not match fulfilment's pattern */
	static String idempotencyKey(String key) {
		if (!IDEMPOTENCY_KEY.matcher(key).matches()) {
			throw new PromotionsBadRequestException("The Idempotency-Key header is not valid");
		}
		return key;
	}

	static int limit(@Nullable Integer limit) {
		return (limit == null) ? 50 : limit;
	}

	/** Marks a response that must not be cached (provider.yaml NoStore). */
	static <T> T noStore(HttpServletResponse response, T body) {
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return body;
	}

}
