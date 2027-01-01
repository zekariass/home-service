package com.homeservice.api.training.web;

import java.util.UUID;
import java.util.regex.Pattern;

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
import com.homeservice.api.training.InvalidTrainingRequestException;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Who may call the training operations (training.yaml "Two audiences", "Permissions", Q1): the
 * signed-in PROVIDER on {@code /api/v1/provider/training/...}, and staff with the operation's
 * permissions in the market named by {@code X-Market} on {@code /api/v1/admin/training/...}.
 * Every other caller is refused with 403; staff without the header with 400.
 * <p>
 * OPEN-QUESTION (P1.T0-C, Q1; https://github.com/zekariass/home-service/pull/94): which roles hold
 * these permissions is open. Placeholder: the contract's proposed codes, held through whatever
 * roles the owner configures.
 */
@Component
class TrainingCallers {

	static final Permission VIEW_MODULES = Permission.of("training.view-modules");

	static final Permission MANAGE_MODULES = Permission.of("training.manage-modules");

	static final Permission PUBLISH_MODULES = Permission.of("training.publish-modules");

	static final Permission VIEW_RECORDS = Permission.of("training.view-records");

	static final Permission RECORD_SIGN_OFFS = Permission.of("training.record-sign-offs");

	static final Permission MANAGE_CERTIFICATIONS = Permission.of("training.manage-certifications");

	static final Permission MANAGE_CERTIFICATION_PATHS = Permission.of("training.manage-certification-paths");

	/** fulfilment.yaml IdempotencyKey's pattern. */
	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9-]{16,64}");

	private final MarketPermissions permissions;

	TrainingCallers(MarketPermissions permissions) {
		this.permissions = permissions;
	}

	/** The signed-in staff user as an actor, after the checks, holding every permission given. */
	Actor staff(Permission... required) {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new TrainingMarketHeaderRequiredException();
		}
		for (Permission permission : required) {
			this.permissions.require(permission);
		}
		return Actor.staff(user.id().toString());
	}

	/** The signed-in provider's account ID; 403 for customers and staff. */
	static UUID providerAccount() {
		AuthenticatedUser user = CurrentUser.require();
		if (user.type() != PrincipalType.PROVIDER) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

	/** @throws InvalidTrainingRequestException for a key that does not match fulfilment's pattern */
	static String idempotencyKey(String key) {
		if (!IDEMPOTENCY_KEY.matcher(key).matches()) {
			throw new InvalidTrainingRequestException("The Idempotency-Key header is not valid");
		}
		return key;
	}

	static int limit(@org.jspecify.annotations.Nullable Integer limit) {
		return (limit == null) ? 50 : limit;
	}

	/** Marks a response that must not be cached (signed URLs, provider.yaml NoStore). */
	static <T> T noStore(HttpServletResponse response, T body) {
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return body;
	}

}
