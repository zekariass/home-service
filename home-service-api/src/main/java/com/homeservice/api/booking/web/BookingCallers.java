package com.homeservice.api.booking.web;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.booking.StaffAccess;
import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Who calls the booking API, and what they may do: customers act on their own requests (their
 * market comes from their token), staff need a permission in the market named by
 * {@code X-Market}. Also the opaque page cursors.
 */
@Component
class BookingCallers {

	static final Permission VIEW_REQUESTS = Permission.of("booking.view-requests");

	static final Permission MANAGE_REQUESTS = Permission.of("booking.manage-requests");

	static final Permission MANAGE_OFFERS = Permission.of("booking.manage-offers");

	static final Permission VIEW_SAFEGUARDING_DETAILS = Permission.of("booking.view-safeguarding-details");

	static final int DEFAULT_LIMIT = 20;

	private static final String CURSOR_PREFIX = "o:";

	private final MarketPermissions permissions;

	BookingCallers(MarketPermissions permissions) {
		this.permissions = permissions;
	}

	/** The signed-in customer's ID (their identity account ID); 403 for staff and providers. */
	UUID customer() {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		if (user.type() != PrincipalType.CUSTOMER) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

	/** The signed-in staff user, who must hold the permission in the market named by X-Market. */
	StaffAccess staff(Permission permission) {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
		this.permissions.require(permission);
		return new StaffAccess(user.id(), this.permissions.has(VIEW_SAFEGUARDING_DETAILS));
	}

	static int limit(@Nullable Integer limit) {
		return (limit != null) ? limit : DEFAULT_LIMIT;
	}

	static int offset(@Nullable String cursor) {
		if (cursor == null) {
			return 0;
		}
		try {
			String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
			if (!decoded.startsWith(CURSOR_PREFIX)) {
				throw new InvalidCursorException();
			}
			int offset = Integer.parseInt(decoded.substring(CURSOR_PREFIX.length()));
			if (offset < 0) {
				throw new InvalidCursorException();
			}
			return offset;
		}
		catch (IllegalArgumentException ex) {
			throw new InvalidCursorException();
		}
	}

	/** The page's items (the service returned one more if there is a next page) and its cursor. */
	static <T> Page<T> page(List<T> fetched, int offset, int limit) {
		boolean more = fetched.size() > limit;
		List<T> items = more ? fetched.subList(0, limit) : fetched;
		String next = more ? Base64.getUrlEncoder().withoutPadding()
			.encodeToString((CURSOR_PREFIX + (offset + limit)).getBytes(StandardCharsets.UTF_8)) : null;
		return new Page<>(List.copyOf(items), next);
	}

	record Page<T>(List<T> items, @Nullable String nextCursor) {

	}

}
