package com.homeservice.api.identity.staff;

import java.util.Objects;

/**
 * What the staff identity provider gave the Admin app after sign-in, for example an OIDC ID token
 * or a SAML assertion. Its form depends on D5. Never log it.
 */
public record StaffCredential(String value) {

	public StaffCredential {
		Objects.requireNonNull(value, "value");
	}

	@Override
	public String toString() {
		return "StaffCredential[redacted]";
	}

}
