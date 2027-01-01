package com.homeservice.api.fulfilment.web;

import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import com.homeservice.api.identity.AccessNotPermittedException;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.CurrentUser;
import com.homeservice.api.identity.MarketPermissions;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.shared.market.MarketScope;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

/**
 * Who calls the fulfilment API, and what they may do: providers and customers act on their own visits
 * (their market comes from their token), staff need a permission in the market named by
 * {@code X-Market} (fulfilment.yaml, permissions in each operation). Also the request checks that run
 * after the caller's: a provider step checks the caller (404, 403 {@code not-visit-lead}) before the
 * body's limits (fulfilment.yaml, order of checks), so the bodies are validated here, not with
 * {@code @Valid}.
 */
@Component
class FulfilmentCallers {

	static final Permission VIEW_VISITS = Permission.of("fulfilment.view-visits");

	static final Permission MANAGE_VISITS = Permission.of("fulfilment.manage-visits");

	static final Permission DECIDE_NO_ACCESS = Permission.of("fulfilment.decide-no-access");

	static final Permission VIEW_GPS_FIXES = Permission.of("fulfilment.view-gps-fixes");

	static final Permission VIEW_RATINGS = Permission.of("fulfilment.view-ratings");

	static final Permission MODERATE_RATINGS = Permission.of("fulfilment.moderate-ratings");

	/** The contract's Idempotency-Key pattern. */
	private static final Pattern IDEMPOTENCY_KEY = Pattern.compile("^[A-Za-z0-9-]{16,64}$");

	private final MarketPermissions permissions;

	private final Validator validator;

	FulfilmentCallers(MarketPermissions permissions, Validator validator) {
		this.permissions = permissions;
		this.validator = validator;
	}

	/** The signed-in provider's account ID; 403 for customers and staff. */
	UUID provider() {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		if (user.type() != PrincipalType.PROVIDER) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

	/** The signed-in customer's ID (their identity account ID); 403 for staff and providers. */
	UUID customer() {
		AuthenticatedUser user = CurrentUser.requireAccountHolder();
		if (user.type() != PrincipalType.CUSTOMER) {
			throw new AccessNotPermittedException();
		}
		return user.id();
	}

	/** The signed-in staff user, in the market named by X-Market (400 without it). */
	UUID staffInMarket() {
		AuthenticatedUser user = CurrentUser.requireStaff();
		if (MarketScope.current().isEmpty()) {
			throw new MarketHeaderRequiredException();
		}
		return user.id();
	}

	/** The signed-in staff user, who must hold every permission in the market named by X-Market. */
	UUID staff(Permission... required) {
		UUID staff = staffInMarket();
		for (Permission permission : required) {
			this.permissions.require(permission);
		}
		return staff;
	}

	boolean has(Permission permission) {
		return this.permissions.has(permission);
	}

	static String idempotencyKey(@Nullable String key) {
		if (key == null || !IDEMPOTENCY_KEY.matcher(key).matches()) {
			throw new InvalidFulfilmentRequestException();
		}
		return key;
	}

	/** The body's Bean Validation limits (the contract's): 400 when one is not met. */
	<T> T valid(T body) {
		Set<ConstraintViolation<T>> violations = this.validator.validate(body);
		if (!violations.isEmpty()) {
			throw new InvalidFulfilmentRequestException();
		}
		return body;
	}

}
