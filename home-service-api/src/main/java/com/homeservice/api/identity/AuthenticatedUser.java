package com.homeservice.api.identity;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/**
 * The principal of the current request, taken from a verified access token.
 * @param type customer, provider or staff
 * @param id the account ID (customers and providers) or the staff user ID; the two never mix
 * @param marketId the market of a customer's or provider's account, in which all their requests
 * act; {@code null} for staff, who act in the market their request names
 * @param sessionId the session (device) of a customer or provider; {@code null} for staff
 * @param authenticatedAt when the user last proved who they are (sign-in or step-up)
 * @param authenticationMethods RFC 8176 values, for example {@code otp} or {@code mfa}
 */
public record AuthenticatedUser(PrincipalType type, UUID id, @Nullable UUID marketId, @Nullable UUID sessionId,
		Instant authenticatedAt, List<String> authenticationMethods) {

	public AuthenticatedUser {
		Objects.requireNonNull(type, "type");
		Objects.requireNonNull(id, "id");
		Objects.requireNonNull(authenticatedAt, "authenticatedAt");
		authenticationMethods = List.copyOf(authenticationMethods);
		if ((type == PrincipalType.STAFF) != (marketId == null && sessionId == null)) {
			throw new IllegalArgumentException("Customers and providers have a market and a session; staff have neither");
		}
	}

	public boolean isStaff() {
		return type == PrincipalType.STAFF;
	}

}
