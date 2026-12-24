package com.homeservice.api.identity.session;

import java.time.Instant;
import java.util.UUID;

import com.homeservice.api.identity.AccountType;

/** The tokens of a session after sign-in or refresh. Never log the token values. */
public record IssuedSession(IssuedAccessToken accessToken, String refreshToken, Instant refreshTokenExpiresAt,
		UUID sessionId, UUID accountId, AccountType accountType) {

	@Override
	public String toString() {
		return "IssuedSession[sessionId=" + sessionId + ", accountType=" + accountType + "]";
	}

}
