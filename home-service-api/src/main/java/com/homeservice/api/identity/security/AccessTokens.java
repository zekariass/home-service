package com.homeservice.api.identity.security;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.security.oauth2.jwt.Jwt;

import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.identity.session.TokenClaims;

/** Reads the principal from a decoded access token. */
final class AccessTokens {

	/** RFC 9068 media type of a JWT access token, in the {@code typ} header. */
	static final String TYPE = "at+jwt";

	private AccessTokens() {
	}

	/** @throws IllegalArgumentException if a claim is missing or malformed */
	static AuthenticatedUser principalOf(Jwt jwt) {
		PrincipalType type = PrincipalType.valueOf(required(jwt.getClaimAsString(TokenClaims.PRINCIPAL_TYPE), "principal_type"));
		UUID id = UUID.fromString(required(jwt.getSubject(), "sub"));
		UUID marketId = optionalUuid(jwt.getClaimAsString(TokenClaims.MARKET_ID));
		UUID sessionId = optionalUuid(jwt.getClaimAsString(TokenClaims.SESSION_ID));
		Instant authenticatedAt = switch (jwt.getClaims().get(TokenClaims.AUTH_TIME)) {
			case Number seconds -> Instant.ofEpochSecond(seconds.longValue());
			case Instant instant -> instant;
			case null, default -> throw new IllegalArgumentException("auth_time is missing");
		};
		List<String> methods = jwt.getClaimAsStringList(TokenClaims.METHODS);
		return new AuthenticatedUser(type, id, marketId, sessionId, authenticatedAt, (methods != null) ? methods : List.of());
	}

	private static String required(@Nullable String value, String claim) {
		if (value == null || value.isBlank()) {
			throw new IllegalArgumentException(claim + " is missing");
		}
		return value;
	}

	private static @Nullable UUID optionalUuid(@Nullable String value) {
		return (value == null) ? null : UUID.fromString(value);
	}

}
