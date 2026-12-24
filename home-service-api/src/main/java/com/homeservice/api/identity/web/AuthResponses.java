package com.homeservice.api.identity.web;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import com.homeservice.api.identity.AccountType;
import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.Permission;
import com.homeservice.api.identity.otp.IssuedChallenge;
import com.homeservice.api.identity.session.IssuedAccessToken;
import com.homeservice.api.identity.session.IssuedSession;

/** Response bodies of the sign-in operations. */
final class AuthResponses {

	static final String BEARER = "Bearer";

	private AuthResponses() {
	}

	/** Contract schema {@code OtpChallenge}. */
	record OtpChallenge(UUID challengeId, Instant expiresAt, Instant resendAvailableAt, int codeLength) {

		static OtpChallenge from(IssuedChallenge challenge) {
			return new OtpChallenge(challenge.challengeId(), challenge.expiresAt(), challenge.resendAvailableAt(),
					challenge.codeLength());
		}

	}

	/** Contract schema {@code SessionTokens}. */
	record SessionTokens(String tokenType, String accessToken, long expiresIn, String refreshToken,
			Instant refreshTokenExpiresAt, UUID sessionId, UUID accountId, AccountType accountType) {

		static SessionTokens from(IssuedSession session) {
			return new SessionTokens(BEARER, session.accessToken().value(), session.accessToken().expiresInSeconds(),
					session.refreshToken(), session.refreshTokenExpiresAt(), session.sessionId(), session.accountId(),
					session.accountType());
		}

		@Override
		public String toString() {
			return "SessionTokens[sessionId=" + sessionId + "]";
		}

	}

	/** Contract schema {@code AccessToken}. */
	record AccessToken(String tokenType, String accessToken, long expiresIn) {

		static AccessToken from(IssuedAccessToken token) {
			return new AccessToken(BEARER, token.value(), token.expiresInSeconds());
		}

		@Override
		public String toString() {
			return "AccessToken[redacted]";
		}

	}

	/** Contract schema {@code Principal}. Market and session are left out for staff. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	record Principal(String principalType, UUID id, @Nullable UUID marketId, @Nullable UUID sessionId,
			Instant authenticatedAt, List<String> authenticationMethods, List<String> permissions) {

		static Principal from(AuthenticatedUser user, List<Permission> permissions) {
			return new Principal(user.type().name(), user.id(), user.marketId(), user.sessionId(), user.authenticatedAt(),
					user.authenticationMethods(), permissions.stream().map(Permission::code).toList());
		}

	}

}
