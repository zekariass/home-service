package com.homeservice.api.identity.security;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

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
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;

import com.homeservice.api.identity.config.IdentityProperties;
import com.homeservice.api.identity.config.IdentitySecrets;
import com.homeservice.api.identity.persistence.StaffUserRepository;
import com.homeservice.api.identity.session.SessionService;
import com.homeservice.api.shared.market.MarketLookup;

/**
 * The API's only security filter chain (Design §15.1, §15.10, §16).
 * <ul>
 * <li>Public: health and info, reading markets ({@code GET /api/v1/markets/**}), the sign-in
 * operations (request a code, verify it, refresh tokens), and payment gateways' webhooks
 * ({@code POST /api/v1/payments/webhooks/**}, billing module), which the gateway's signature
 * authenticates instead of an access token, and the payment-link operations
 * ({@code POST /api/v1/payment-links/...}, billing module), which the link's token in the request
 * body authenticates.</li>
 * <li>Every other {@code /api/v1} request needs a valid access token: 401 otherwise.</li>
 * <li>Every other path is denied.</li>
 * </ul>
 * Stateless: no HTTP session, no cookies, so no CSRF token is needed; clients send the access token
 * as a bearer token on each request. The public sign-in operations ignore an {@code Authorization}
 * header, so a client holding an expired access token can still refresh or sign in again.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

	static final String[] PUBLIC_SIGN_IN_PATHS = { "/api/v1/auth/otp/challenges", "/api/v1/auth/otp/verifications",
			"/api/v1/auth/tokens/refresh" };

	/**
	 * Payment gateways' webhooks: verified by the billing module with the gateway's signature. Exactly
	 * the endpoint's path: anything under or beside it still needs a token.
	 */
	static final String PAYMENT_WEBHOOKS = "/api/v1/payments/webhooks/{gateway}/{marketCode}";

	/**
	 * The payment-link operations: the link's token in the request body is the credential, checked by
	 * the billing module. Exactly these paths.
	 */
	static final String[] PAYMENT_LINK_PATHS = { "/api/v1/payment-links/checkout", "/api/v1/payment-links/attempts",
			"/api/v1/payment-links/attempts/{attemptId}/status", "/api/v1/payment-links/attempts/{attemptId}/return" };

	/**
	 * Tolerance for a token's {@code nbf} only, for clock differences between instances. Expiry
	 * stays exact ({@link AccessTokenValidator}).
	 */
	static final Duration NOT_BEFORE_SKEW = Duration.ofSeconds(30);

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
				.requestMatchers(HttpMethod.POST, PAYMENT_WEBHOOKS).permitAll()
				.requestMatchers(HttpMethod.POST, PAYMENT_LINK_PATHS).permitAll()
				.requestMatchers("/api/v1/**").authenticated()
				.anyRequest().denyAll())
			.oauth2ResourceServer(resourceServer -> resourceServer
				.bearerTokenResolver(bearerTokenResolver())
				.jwt(jwt -> jwt.decoder(accessTokenDecoder)
					.jwtAuthenticationConverter(token -> new AuthenticatedUserToken(AccessTokens.principalOf(token))))
				.authenticationEntryPoint(problems)
				.accessDeniedHandler(problems))
			.exceptionHandling(exceptions -> exceptions.authenticationEntryPoint(problems).accessDeniedHandler(problems))
			.addFilterAfter(new AuthenticatedMarketFilter(markets, exceptionResolver), BearerTokenAuthenticationFilter.class);
		return http.build();
	}

	/**
	 * The bearer token of a request, except on the public sign-in operations, payment webhooks and
	 * payment-link operations, which need none (a gateway's own {@code Authorization} header must not
	 * be read as one, and a link operation never acts as a signed-in user).
	 */
	static BearerTokenResolver bearerTokenResolver() {
		RequestMatcher publicSignIn = new OrRequestMatcher(Stream.concat(Arrays.stream(PUBLIC_SIGN_IN_PATHS),
				Stream.concat(Stream.of(PAYMENT_WEBHOOKS), Arrays.stream(PAYMENT_LINK_PATHS)))
			.map(path -> (RequestMatcher) PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, path))
			.toList());
		DefaultBearerTokenResolver defaults = new DefaultBearerTokenResolver();
		return request -> publicSignIn.matches(request) ? null : defaults.resolve(request);
	}

	/** Verifies the API's own access tokens with the signing key's public half. */
	@Bean
	JwtDecoder accessTokenDecoder(IdentitySecrets secrets, IdentityProperties properties, SessionService sessions,
			StaffUserRepository staffUsers, Clock clock) {
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(secrets.publicKey())
			.signatureAlgorithm(SignatureAlgorithm.RS256)
			.validateType(false)
			.build();
		// One clock for issuing and checking, so tests can move time. The skew applies to nbf only in
		// effect: AccessTokenValidator refuses a token from its exp on.
		JwtTimestampValidator timestamps = new JwtTimestampValidator(NOT_BEFORE_SKEW);
		timestamps.setClock(clock);
		timestamps.setAllowEmptyExpiryClaim(false);
		decoder.setJwtValidator(new AccessTokenValidator(
				List.of(timestamps, new JwtIssuerValidator(properties.tokens().issuer())), sessions, staffUsers, clock));
		return decoder;
	}

}
