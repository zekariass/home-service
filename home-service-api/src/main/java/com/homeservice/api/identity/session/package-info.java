/**
 * Sign-in, sessions and tokens. Internal.
 * <p>
 * <b>Why not Spring Authorization Server.</b> Spring Security 7.2 (Spring Boot 4.2) includes the
 * authorization server, but it is built around standard OAuth2 grants for third-party clients.
 * Phone OTP is not one of them, so it would need a custom grant. Its refresh-token rotation
 * rejects a replayed token without revoking the token family, and its JDBC authorization store
 * keeps token values rather than hashes. home-service has no third-party clients, so this module
 * issues tokens itself with Spring Security's own JOSE support ({@code NimbusJwtEncoder}, already
 * on the classpath through the resource-server starter). The API validates them as an OAuth2
 * resource server. Design §15.10 allows "Spring Authorization Server or an equivalent". When D5
 * picks a staff identity provider, its tokens can be accepted by the same resource-server setup.
 * <p>
 * <b>Tokens.</b> Access tokens are RS256 JWTs with a short lifetime. A customer's or provider's
 * token carries its session ID, and is accepted only while the session is active, so revoking a
 * session ends its access tokens at once. Refresh tokens are 256 random bits, stored as SHA-256
 * hashes. Each is single-use: a refresh marks it used and returns the next one. Presenting a used
 * token again, or presenting a token from another device, revokes the session.
 */
@NullMarked
package com.homeservice.api.identity.session;

import org.jspecify.annotations.NullMarked;
