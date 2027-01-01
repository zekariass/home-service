package com.homeservice.api.support.web;

import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.ResponseStatus;

import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.shared.market.MarketScope;
import com.homeservice.api.shared.statemachine.Actor;
import com.homeservice.api.support.SafeguardingBadRequestException;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Who may call the safeguarding operations (support.yaml, "One audience"): staff with the
 * operation's permissions in the market named by {@code X-Market}. Every other caller is refused
 * with 403 (customers and providers included); staff without the header with 400.
 */
@Component
class SafeguardingCallers {

	/** fulfilment.yaml IdempotencyKey's pattern. */
	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("[A-Za-z0-9-]{16,64}");

	private final MarketPermissions permissions;

	SafeguardingCallers(MarketPermissions permissions) {
		this.permissions = permissions;
	}

	/** The signed-in staff user as an actor, after the checks, holding every permission given. */
	Actor staff(Permission... required) {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
		for (Permission permission : required) {
			this.permissions.require(permission);
		}
		return Actor.staff(user.id().toString());
	}

	boolean has(Permission permission) {
		return this.permissions.has(permission);
	}

	static UUID staffId(Actor staff) {
		return UUID.fromString(staff.id());
	}

	/** @throws SafeguardingBadRequestException for a key that does not match fulfilment's pattern */
	static String idempotencyKey(String key) {
		if (!IDEMPOTENCY_KEY.matcher(key).matches()) {
			throw new SafeguardingBadRequestException("The Idempotency-Key header is not valid");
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

	/** A staff safeguarding operation was called without the X-Market header. Answered with 400. */
	@ResponseStatus(code = HttpStatus.BAD_REQUEST, reason = "The X-Market header is required.")
	static class MarketHeaderRequiredException extends RuntimeException {

		MarketHeaderRequiredException() {
			super("The X-Market header is required");
		}

	}

}
