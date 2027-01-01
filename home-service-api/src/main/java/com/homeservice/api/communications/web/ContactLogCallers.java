package com.homeservice.api.communications.web;

import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.communications.RecordRef;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Who calls the contact log API: staff only (customer and provider tokens get 403), with the
 * operation's permissions in the market named by {@code X-Market} (400 without it; 403 without a
 * permission, with the same generic body for every refusal).
 */
@Component
class ContactLogCallers {

	/** The contract's RecordType values; any other is a 400. */
	static final Set<String> RECORD_TYPES = Set.of("booking.request", "scheduling.agreement", "scheduling.occurrence",
			"assignment.assignment", "billing.invoice", "provider.provider", "customer.customer", "support.case");

	/** The contract's Idempotency-Key pattern. */
	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9-]{16,64}$");

	private final MarketPermissions permissions;

	ContactLogCallers(MarketPermissions permissions) {
		this.permissions = permissions;
	}

	/** The signed-in staff user, who must hold every permission in the market named by X-Market. */
	UUID staff(Permission... required) {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
		for (Permission permission : required) {
			this.permissions.require(permission);
		}
		return user.id();
	}

	boolean has(Permission permission) {
		return this.permissions.has(permission);
	}

	static String idempotencyKey(@Nullable String key) {
		if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
			throw new InvalidContactLogRequestException();
		}
		return key;
	}

	/** A record of a type the contract names. */
	static RecordRef record(String recordType, UUID recordId) {
		if (!RECORD_TYPES.contains(recordType)) {
			throw new InvalidContactLogRequestException();
		}
		return RecordRef.of(recordType, recordId);
	}

}
