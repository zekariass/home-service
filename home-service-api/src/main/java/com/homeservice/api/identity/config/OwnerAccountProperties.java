package com.homeservice.api.identity.config;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The owner account (Plan D16, markets.yaml GO-LIVE): the one staff identity that may decide a
 * market's go-live, named by the cell's deployment configuration, never through the API. It is the
 * owner's subject at the staff identity provider (D5), with that provider's issuer. Unset, there is
 * no owner account, and every go-live decision is refused (fail closed).
 *
 * @param identityProvider the staff identity provider's issuer, as stored on the staff user
 * @param subject the owner's subject at that provider
 */
@ConfigurationProperties("home-service.identity.owner-account")
public record OwnerAccountProperties(@Nullable String identityProvider, @Nullable String subject) {

	public OwnerAccountProperties {
		identityProvider = blankToNull(identityProvider);
		subject = blankToNull(subject);
		if ((identityProvider == null) != (subject == null)) {
			throw new IllegalStateException(
					"home-service.identity.owner-account needs both identity-provider and subject, or neither");
		}
	}

	/** Whether the configuration names an owner account. */
	public boolean configured() {
		return this.subject != null;
	}

	private static @Nullable String blankToNull(@Nullable String value) {
		return value == null || value.isBlank() ? null : value;
	}

}
