package com.homeservice.api.identity.session;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;

import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;

import com.homeservice.api.identity.PrincipalType;
import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.identity.config.IdentitySecrets;
import com.homeservice.api.identity.persistence.UserAccountEntity;
import com.homeservice.api.identity.persistence.UserSessionEntity;
import com.homeservice.api.shared.id.UuidV7;

/** Signs access tokens (RS256) with the configured key, timed by the application {@code Clock}. */
@Component
public class AccessTokenIssuer {

	private final JwtEncoder encoder;

	private final String keyId;

	private final IdentityProperties.Tokens settings;

	private final Clock clock;

	public AccessTokenIssuer(IdentitySecrets secrets, IdentityProperties properties, Clock clock) {
		this.keyId = secrets.keyId();
		this.encoder = NimbusJwtEncoder.withKeyPair(secrets.publicKey(), secrets.privateKey())
			.algorithm(SignatureAlgorithm.RS256)
			.jwkPostProcessor(key -> key.keyID(secrets.keyId()))
			.build();
		this.settings = properties.tokens();
		this.clock = clock;
	}

	/** An access token for a customer's or provider's session, verified at the session's last verification. */
	public IssuedAccessToken issueForSession(UserAccountEntity account, UserSessionEntity session) {
		UUID marketId = Objects.requireNonNull(account.getMarketId(), "marketId");
		return issue(TokenClaims.APP_AUDIENCE, account.getAccountType().principalType(),
				Objects.requireNonNull(account.getId(), "id"), settings.accessTokenLifetime(),
				session.getAuthenticatedAt(), List.of(TokenClaims.METHOD_OTP), claims -> claims
					.claim(TokenClaims.MARKET_ID, marketId.toString())
					.claim(TokenClaims.SESSION_ID, Objects.requireNonNull(session.getId(), "sessionId").toString()));
	}

	/**
	 * A staff access token, for {@code StaffSignInService} only: staff tokens are issued solely after
	 * the staff identity provider has verified the user with MFA.
	 */
	public IssuedAccessToken issueForStaff(UUID staffUserId, Instant authenticatedAt, List<String> methods) {
		return issue(TokenClaims.STAFF_AUDIENCE, PrincipalType.STAFF, staffUserId, settings.staffAccessTokenLifetime(),
				authenticatedAt, methods, claims -> claims);
	}

	private IssuedAccessToken issue(String audience, PrincipalType type, UUID subject, Duration lifetime,
			Instant authenticatedAt, List<String> methods,
			UnaryOperator<JwtClaimsSet.Builder> extra) {
		Instant now = clock.instant();
		Instant expiresAt = now.plus(lifetime);
		JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
			.issuer(settings.issuer())
			.subject(subject.toString())
			.audience(List.of(audience))
			.issuedAt(now)
			.notBefore(now)
			.expiresAt(expiresAt)
			.id(UuidV7.next().toString())
			.claim(TokenClaims.PRINCIPAL_TYPE, type.name())
			.claim(TokenClaims.AUTH_TIME, authenticatedAt.getEpochSecond())
			.claim(TokenClaims.METHODS, List.copyOf(methods));
		JwsHeader header = JwsHeader.with(SignatureAlgorithm.RS256).keyId(keyId).type("at+jwt").build();
		String value = encoder.encode(JwtEncoderParameters.from(header, extra.apply(claims).build())).getTokenValue();
		return new IssuedAccessToken(value, expiresAt, lifetime.toSeconds());
	}

}
