package com.homeservice.api.identity.security;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.actuate.info.InfoEndpoint;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.identity.config.IdentitySecrets;
import com.homeservice.api.identity.session.SessionService;
import com.homeservice.api.shared.market.MarketLookup;

/**
 * The API's only security filter chain (Design §15.1, §15.10, §16).
 * <ul>
 * <li>Public: health and info, reading markets ({@code GET /api/v1/markets/**}), and the sign-in
 * operations (request a code, verify it, refresh tokens).</li>
 * <li>Every other {@code /api/v1} request needs a valid access token: 401 otherwise.</li>
 * <li>Every other path is denied.</li>
 * </ul>
 * Stateless: no HTTP session, no cookies, so no CSRF token is needed; clients send the access token
 * as a bearer token on each request.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

	static final String[] PUBLIC_SIGN_IN_PATHS = { "/api/v1/auth/otp/challenges", "/api/v1/auth/otp/verifications",
			"/api/v1/auth/tokens/refresh" };

	@Bean
	SecurityFilterChain apiSecurityFilterChain(HttpSecurity http, JwtDecoder accessTokenDecoder, MarketLookup markets,
			@Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) throws Exception {
		ProblemSecurityHandlers problems = new ProblemSecurityHandlers(exceptionResolver);
		http.csrf(AbstractHttpConfigurer::disable)
			.httpBasic(AbstractHttpConfigurer::disable)
			.formLogin(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable)
			.requestCache(AbstractHttpConfigurer::disable)
			.sessionManagement(sessions -> sessions.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(requests -> requests
				.requestMatchers(EndpointRequest.to(HealthEndpoint.class, InfoEndpoint.class)).permitAll()
				.requestMatchers(HttpMethod.GET, "/api/v1/markets/**").permitAll()
				.requestMatchers(HttpMethod.POST, PUBLIC_SIGN_IN_PATHS).permitAll()
				.requestMatchers("/api/v1/**").authenticated()
				.anyRequest().denyAll())
			.oauth2ResourceServer(resourceServer -> resourceServer
				.jwt(jwt -> jwt.decoder(accessTokenDecoder)
					.jwtAuthenticationConverter(token -> new AuthenticatedUserToken(AccessTokens.principalOf(token))))
				.authenticationEntryPoint(problems)
				.accessDeniedHandler(problems))
			.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(problems).accessDeniedHandler(problems))
			.addFilterAfter(new AuthenticatedMarketFilter(markets, exceptionResolver), BearerTokenAuthenticationFilter.class);
		return http.build();
	}

	/** Verifies the API's own access tokens with the signing key's public half. */
	@Bean
	JwtDecoder accessTokenDecoder(IdentitySecrets secrets, IdentityProperties properties, SessionService sessions,
			Clock clock) {
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(secrets.publicKey())
			.signatureAlgorithm(SignatureAlgorithm.RS256)
			.validateType(false)
			.build();
		// One clock for issuing and checking, so tests can move time; no skew, as the API checks its own tokens.
		JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
		timestamps.setClock(clock);
		timestamps.setAllowEmptyExpiryClaim(false);
		decoder.setJwtValidator(new AccessTokenValidator(
				List.of(timestamps, new JwtIssuerValidator(properties.tokens().issuer())), sessions, clock));
		return decoder;
	}

}
