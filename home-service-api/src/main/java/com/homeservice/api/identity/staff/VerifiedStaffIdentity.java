package com.homeservice.api.identity.staff;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * A staff user as the identity provider verified them.
 * @param identityProvider which provider (its issuer)
 * @param subject the user's stable ID at that provider
 * @param authenticatedAt when the provider authenticated the user
 * @param methods RFC 8176 values the provider asserted, which must include {@code mfa}
 */
public record VerifiedStaffIdentity(String identityProvider, String subject, Instant authenticatedAt,
		List<String> methods) {

	public VerifiedStaffIdentity {
		Objects.requireNonNull(identityProvider, "identityProvider");
		Objects.requireNonNull(subject, "subject");
		Objects.requireNonNull(authenticatedAt, "authenticatedAt");
		methods = List.copyOf(methods);
	}

}
