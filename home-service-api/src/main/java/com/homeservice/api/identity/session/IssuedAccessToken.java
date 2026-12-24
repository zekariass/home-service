package com.homeservice.api.identity.session;

import java.time.Instant;

/** A signed access token. Never log {@code value}. */
public record IssuedAccessToken(String value, Instant expiresAt, long expiresInSeconds) {

	@Override
	public String toString() {
		return "IssuedAccessToken[expiresAt=" + expiresAt + "]";
	}

}
