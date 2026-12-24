package com.homeservice.api.identity.security;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;

import com.homeservice.api.identity.AuthenticatedUser;
import com.homeservice.api.identity.session.SessionService;
import com.homeservice.api.identity.session.TokenClaims;
import com.homeservice.api.shared.market.MarketScope;

/**
 * Checks a decoded access token, stopping at the first failure:
 * <ol>
 * <li>the standard checks (expiry against the application {@code Clock}, issuer);</li>
 * <li>the token is refused from its expiry instant on (RFC 7519 §4.1.4: "on or after"), where the
 * standard check refuses it only after that instant;</li>
 * <li>{@code typ} is {@value AccessTokens#TYPE};</li>
 * <li>the claims are well formed, and the audience matches the principal type, so a customer or
 * provider token is never taken for a staff token (Design §15.10);</li>
 * <li>a staff token asserts MFA;</li>
 * <li>a customer's or provider's session is still active, so revoking a session (sign-out,
 * refresh-token reuse) ends its access tokens at once, not only when they expire.</li>
 * </ol>
 */
final class AccessTokenValidator implements OAuth2TokenValidator<Jwt> {

	private final List<OAuth2TokenValidator<Jwt>> standard;

	private final SessionService sessions;

	private final Clock clock;

	AccessTokenValidator(List<OAuth2TokenValidator<Jwt>> standard, SessionService sessions, Clock clock) {
		this.standard = List.copyOf(standard);
		this.sessions = sessions;
		this.clock = clock;
	}

	@Override
	public OAuth2TokenValidatorResult validate(Jwt jwt) {
		for (OAuth2TokenValidator<Jwt> validator : standard) {
			OAuth2TokenValidatorResult result = validator.validate(jwt);
			if (result.hasErrors()) {
				return result;
			}
		}
		Instant expiresAt = jwt.getExpiresAt();
		if (expiresAt == null || !clock.instant().isBefore(expiresAt)) {
			return invalid("The token has expired.");
		}
		if (!AccessTokens.TYPE.equals(jwt.getHeaders().get("typ"))) {
			return invalid("The token is not an access token.");
		}
		AuthenticatedUser user;
		try {
			user = AccessTokens.principalOf(jwt);
		}
		catch (IllegalArgumentException ex) {
			return invalid("The token's claims are malformed.");
		}
		List<String> audience = Objects.requireNonNullElse(jwt.getAudience(), List.of());
		String expectedAudience = user.isStaff() ? TokenClaims.STAFF_AUDIENCE : TokenClaims.APP_AUDIENCE;
		if (!audience.contains(expectedAudience)) {
			return invalid("The token's audience does not match its principal.");
		}
		if (user.isStaff()) {
			return user.authenticationMethods().contains(TokenClaims.METHOD_MFA) ? OAuth2TokenValidatorResult.success()
					: invalid("A staff token requires multi-factor authentication.");
		}
		boolean active = MarketScope.call(Objects.requireNonNull(user.marketId()),
				() -> sessions.isActive(Objects.requireNonNull(user.sessionId())));
		return active ? OAuth2TokenValidatorResult.success() : invalid("The session is no longer active.");
	}

	private static OAuth2TokenValidatorResult invalid(String description) {
		return OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
	}

}
